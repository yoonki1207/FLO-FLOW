package io.github.yoonki1207.floflow.api.listener;

import io.github.yoonki1207.floflow.api.service.UploadService;
import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Receives validation requests the worker gave up on. When the worker's retries run out it
 * rejects the request, and RabbitMQ moves it from the request queue to this dead-letter queue.
 * Reading it here takes it off the queue; the upload's FAILED status is the lasting record.
 */
@Component
public class UploadValidationFailureListener {

    private final UploadService uploadService;

    public UploadValidationFailureListener(UploadService uploadService) {
        this.uploadService = uploadService;
    }

    @RabbitListener(queues = UploadQueues.VALIDATION_REQUESTS_DLQ)
    public void onFailedRequest(UploadValidationRequest request) {
        uploadService.markValidationFailed(request.uploadId());
    }

}
