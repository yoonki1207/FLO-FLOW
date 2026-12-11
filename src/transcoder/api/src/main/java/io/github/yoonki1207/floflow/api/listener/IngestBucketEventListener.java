package io.github.yoonki1207.floflow.api.listener;

import io.github.yoonki1207.floflow.api.dto.BucketEvent;
import io.github.yoonki1207.floflow.api.service.IngestBatchService;
import io.github.yoonki1207.floflow.common.IngestQueues;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Receives the storage's word that a batch's signal file was uploaded to the ingest bucket. The
 * storage is told to report only those files; see {@code S3Config}.
 */
@Component
public class IngestBucketEventListener {

    private final IngestBatchService ingestBatchService;

    public IngestBucketEventListener(IngestBatchService ingestBatchService) {
        this.ingestBatchService = ingestBatchService;
    }

    @RabbitListener(queues = IngestQueues.BUCKET_EVENTS)
    public void onEvent(BucketEvent event) {
        ingestBatchService.onSignal(event.path());
    }

}
