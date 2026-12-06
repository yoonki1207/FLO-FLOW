package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.repository.TranscodeJobRepository;
import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.TranscodeRequest;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Starts the transcoding of uploads: records a job and asks the transcode-worker to run it.
 */
@Service
public class TranscodeJobService {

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
     * Where a job's HLS files are stored: {@code hls/{uploadId}/{jobId}/}. Each job has its own
     * folder, so one job never overwrites another's files, and all of an upload's output sits
     * under one prefix.
     */
    static String outputPrefix(UUID uploadId, UUID jobId) {
        return "hls/" + uploadId + "/" + jobId + "/";
    }

}
