package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * The safety net for uploads that never get a verdict. Whatever went wrong on the way (a lost
 * message, a crash, a database outage while recording the verdict), the upload ends up still
 * PENDING. This marks such uploads FAILED once they pass a deadline, so none waits forever.
 *
 * <p>It looks only at status and age, not at the cause, so it also catches failures nobody has
 * thought of yet. A verdict that arrives after the deadline still replaces FAILED.
 */
@Service
public class PendingUploadTimeout {

    private static final Logger log = LoggerFactory.getLogger(PendingUploadTimeout.class);

    /** Shown to the client. Differs from the dead-letter reason so the two cases can be told apart. */
    static final String TIMED_OUT_REASON = "The server did not finish checking the file in time.";

    private final UploadRepository uploadRepository;
    private final Duration deadline;

    public PendingUploadTimeout(UploadRepository uploadRepository,
            @Value("${upload.pending.deadline:10m}") Duration deadline) {
        this.uploadRepository = uploadRepository;
        this.deadline = deadline;
    }

    /**
     * Marks uploads still PENDING after the deadline as FAILED. Runs on a timer, first right
     * after startup, so uploads that passed the deadline while the api was down are caught too.
     *
     * @return how many uploads were marked FAILED
     */
    @Scheduled(fixedDelayString = "${upload.pending.check-delay-ms:60000}")
    public int failOverdueUploads() {
        Instant cutoff = Instant.now().minus(deadline);
        int failed = uploadRepository.failPendingCreatedBefore(cutoff, TIMED_OUT_REASON);
        if (failed > 0) {
            log.warn("Marked {} upload(s) FAILED: still PENDING {} seconds after they were created",
                    failed, deadline.toSeconds());
        }
        return failed;
    }

}
