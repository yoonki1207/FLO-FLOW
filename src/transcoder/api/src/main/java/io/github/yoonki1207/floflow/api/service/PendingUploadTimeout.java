package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The safety net for uploads that never get a verdict. Whatever went wrong on the way (a lost
 * message, a crash, a database outage while recording the verdict), the upload ends up still
 * PENDING. This asks the worker to check such an upload again, and marks it FAILED once it
 * passes a deadline, so none waits forever.
 *
 * <p>It looks only at status and age, not at the cause, so it also catches failures nobody has
 * thought of yet. For the same reason it cannot tell a lost request from a slow one, and the
 * worker may check an upload twice; both checks give the same verdict. A verdict that arrives
 * after the deadline still replaces FAILED.
 */
@Service
public class PendingUploadTimeout {

    private static final Logger log = LoggerFactory.getLogger(PendingUploadTimeout.class);

    /** Shown to the client. Differs from the dead-letter reason so the two cases can be told apart. */
    static final String TIMED_OUT_REASON = "The server did not finish checking the file in time.";

    private final UploadRepository uploadRepository;
    private final OutboxService outbox;
    private final TransactionTemplate transaction;
    private final Duration requestAgainAfter;
    private final Duration deadline;

    public PendingUploadTimeout(UploadRepository uploadRepository, OutboxService outbox, TransactionTemplate transaction,
            @Value("${upload.pending.request-again-after:10m}") Duration requestAgainAfter,
            @Value("${upload.pending.deadline:30m}") Duration deadline) {
        this.uploadRepository = uploadRepository;
        this.outbox = outbox;
        this.transaction = transaction;
        this.requestAgainAfter = requestAgainAfter;
        this.deadline = deadline;
    }

    /**
     * Runs on a timer, first right after startup, so uploads that passed the deadline while the
     * api was down are caught too. Giving up comes first, so an upload past the deadline is not
     * asked about once more.
     */
    @Scheduled(fixedDelayString = "${upload.pending.check-delay-ms:60000}")
    public void checkPendingUploads() {
        failOverdueUploads();
        requestValidationAgain();
    }

    /**
     * Marks uploads still PENDING after the deadline as FAILED.
     *
     * @return how many uploads were marked FAILED
     */
    public int failOverdueUploads() {
        Instant cutoff = Instant.now().minus(deadline);
        int failed = uploadRepository.failPendingCreatedBefore(cutoff, TIMED_OUT_REASON);
        if (failed > 0) {
            log.warn("Marked {} upload(s) FAILED: still PENDING {} seconds after they were created",
                    failed, deadline.toSeconds());
        }
        return failed;
    }

    /**
     * Sends a new validation request for each upload still PENDING some time after its last one.
     * The new request is an ordinary outbox message, so the relay publishes it like the first.
     *
     * @return how many uploads were asked about again
     */
    public int requestValidationAgain() {
        Instant now = Instant.now();
        List<Upload> waiting = uploadRepository.findByStatusAndValidationRequestedAtBefore(
                UploadStatus.PENDING, now.minus(requestAgainAfter));

        for (Upload upload : waiting) {
            // The request and the time it was made are saved together or not at all. With only
            // the request saved, the next run would find the upload again and send one more.
            transaction.executeWithoutResult(status -> {
                uploadRepository.markValidationRequested(upload.getId(), now);
                outbox.enqueue(UploadQueues.VALIDATION_REQUESTS, new UploadValidationRequest(
                        upload.getId(), UploadService.originalKey(upload.getId(), upload.getFormat())));
            });
        }

        if (!waiting.isEmpty()) {
            log.warn("Asked the worker again to check {} upload(s): still PENDING {} seconds after the last request",
                    waiting.size(), requestAgainAfter.toSeconds());
        }
        return waiting.size();
    }

}
