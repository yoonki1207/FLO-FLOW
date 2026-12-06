package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.repository.TranscodeJobRepository;
import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.TranscodeRequest;
import io.github.yoonki1207.floflow.common.TranscodeResult;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transcoding of uploads: records a job, asks the transcode-worker to run it, and records how it
 * ended.
 */
@Service
public class TranscodeJobService {

    private static final Logger log = LoggerFactory.getLogger(TranscodeJobService.class);

    private final TranscodeJobRepository transcodeJobRepository;
    private final OutboxService outbox;

    public TranscodeJobService(TranscodeJobRepository transcodeJobRepository, OutboxService outbox) {
        this.transcodeJobRepository = transcodeJobRepository;
        this.outbox = outbox;
    }

    /**
     * Records a new job for the upload and queues its request. Both are written in the caller's
     * transaction, so they are saved if and only if the caller's own changes are. MANDATORY makes
     * a call outside a transaction fail at once.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void start(Upload upload) {
        UUID jobId = UUID.randomUUID();
        transcodeJobRepository.save(new TranscodeJob(jobId, upload.getId(), Instant.now()));
        outbox.enqueue(TranscodeQueues.REQUESTS, new TranscodeRequest(
                jobId,
                upload.getId(),
                UploadService.originalKey(upload.getId(), upload.getFormat()),
                outputPrefix(upload.getId(), jobId)));
    }

    /**
     * Records that a job finished. Applying the same result twice leaves the same state. A result
     * also replaces FAILED: the same request can be delivered twice, and one delivery may give up
     * while the other stores every file.
     */
    public void applyResult(TranscodeResult result) {
        Optional<TranscodeJob> found = transcodeJobRepository.findById(result.jobId());
        if (found.isEmpty()) {
            log.warn("Ignoring a result for unknown transcode job {}", result.jobId());
            return;
        }

        TranscodeJob job = found.get();
        job.succeed(result.masterPlaylistKey());
        transcodeJobRepository.save(job);
    }

    /**
     * Records that the transcode-worker gave up on a job. Only a QUEUED job changes: if another
     * delivery of the same request already succeeded, its files are stored and the job stays
     * SUCCEEDED.
     */
    public void markFailed(UUID jobId) {
        Optional<TranscodeJob> found = transcodeJobRepository.findById(jobId);
        if (found.isEmpty()) {
            log.warn("Ignoring a failed request for unknown transcode job {}", jobId);
            return;
        }

        TranscodeJob job = found.get();
        if (job.getStatus() != TranscodeJobStatus.QUEUED) {
            log.info("Transcode job {} already has status {}, so the failed request is ignored", jobId, job.getStatus());
            return;
        }

        job.fail();
        transcodeJobRepository.save(job);
        log.warn("Transcode job {} is FAILED: the transcode-worker gave up after its retries", jobId);
    }

    /** The upload's newest job, if it has any. */
    public Optional<TranscodeJob> latestJob(UUID uploadId) {
        return transcodeJobRepository.findFirstByUploadIdOrderByCreatedAtDesc(uploadId);
    }

    /** The newest job of each given upload, keyed by upload id. Uploads with no job are left out. */
    public Map<UUID, TranscodeJob> latestJobs(Collection<UUID> uploadIds) {
        BinaryOperator<TranscodeJob> newer = (a, b) -> a.getCreatedAt().isAfter(b.getCreatedAt()) ? a : b;
        return transcodeJobRepository.findByUploadIdIn(uploadIds).stream()
                .collect(Collectors.toMap(TranscodeJob::getUploadId, job -> job, newer));
    }

    /**
     * Where a job's HLS files are stored: {@code hls/{uploadId}/{jobId}/}. Each job has its own
     * folder, so one job never overwrites another's files, and all of an upload's output sits
     * under one prefix.
     */
    static String outputPrefix(UUID uploadId, UUID jobId) {
        return "hls/" + uploadId + "/" + jobId + "/";
    }

}
