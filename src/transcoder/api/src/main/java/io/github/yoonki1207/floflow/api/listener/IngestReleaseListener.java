package io.github.yoonki1207.floflow.api.listener;

import io.github.yoonki1207.floflow.api.service.IngestReleaseService;
import io.github.yoonki1207.floflow.common.IngestQueues;
import io.github.yoonki1207.floflow.common.IngestReleaseRequest;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Receives the api's own requests to take in one release of an uploaded batch. The work goes
 * through a queue instead of running where the batch is registered, so it runs on this
 * listener's thread, one release at a time, and a request that was being handled when the api
 * stopped is delivered again.
 */
@Component
public class IngestReleaseListener {

    private final IngestReleaseService ingestReleaseService;

    public IngestReleaseListener(IngestReleaseService ingestReleaseService) {
        this.ingestReleaseService = ingestReleaseService;
    }

    @RabbitListener(queues = IngestQueues.RELEASE_REQUESTS)
    public void onRequest(IngestReleaseRequest request) {
        ingestReleaseService.process(request.batchReleaseId());
    }

}
