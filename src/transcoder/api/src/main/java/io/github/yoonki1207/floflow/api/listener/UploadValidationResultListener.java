package io.github.yoonki1207.floflow.api.listener;

import io.github.yoonki1207.floflow.api.service.UploadService;
import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationResult;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Receives the worker's verdicts. It plays the part a controller plays for HTTP: take the
 * message in and hand it to the service.
 */
@Component
public class UploadValidationResultListener {

    private final UploadService uploadService;

    public UploadValidationResultListener(UploadService uploadService) {
        this.uploadService = uploadService;
    }

    @RabbitListener(queues = UploadQueues.VALIDATION_RESULTS)
    public void onResult(UploadValidationResult result) {
        uploadService.applyValidationResult(result);
    }

}
