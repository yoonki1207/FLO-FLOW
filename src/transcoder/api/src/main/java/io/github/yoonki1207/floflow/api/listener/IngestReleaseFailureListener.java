package io.github.yoonki1207.floflow.api.listener;

import io.github.yoonki1207.floflow.api.service.IngestReleaseService;
import io.github.yoonki1207.floflow.common.IngestQueues;
import io.github.yoonki1207.floflow.common.IngestReleaseRequest;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Receives requests to take in a release that the api gave up on. When the retries of
 * {@link IngestReleaseListener} run out it rejects the request, and RabbitMQ moves it from the
 * request queue to this dead-letter queue. Reading it here takes it off the queue; the release
 * folder's FAILED status is the lasting record.
 */
@Component
public class IngestReleaseFailureListener {

    private final IngestReleaseService ingestReleaseService;

    public IngestReleaseFailureListener(IngestReleaseService ingestReleaseService) {
        this.ingestReleaseService = ingestReleaseService;
    }

    @RabbitListener(queues = IngestQueues.RELEASE_REQUESTS_DLQ)
    public void onFailedRequest(IngestReleaseRequest request) {
        ingestReleaseService.markFailed(request.batchReleaseId());
    }

}
