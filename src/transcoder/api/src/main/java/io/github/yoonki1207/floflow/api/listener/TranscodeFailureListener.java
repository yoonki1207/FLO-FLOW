package io.github.yoonki1207.floflow.api.listener;

import io.github.yoonki1207.floflow.api.service.TranscodeJobService;
import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.TranscodeRequest;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Receives transcode requests the transcode-worker gave up on. When its retries run out it rejects
 * the request, and RabbitMQ moves it from the request queue to this dead-letter queue. Reading it
 * here takes it off the queue; the job's FAILED status is the lasting record.
 */
@Component
public class TranscodeFailureListener {

    private final TranscodeJobService transcodeJobService;

    public TranscodeFailureListener(TranscodeJobService transcodeJobService) {
        this.transcodeJobService = transcodeJobService;
    }

    @RabbitListener(queues = TranscodeQueues.REQUESTS_DLQ)
    public void onFailedRequest(TranscodeRequest request) {
        transcodeJobService.markFailed(request.jobId());
    }

}
