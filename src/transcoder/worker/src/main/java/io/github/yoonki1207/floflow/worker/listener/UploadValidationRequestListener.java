package io.github.yoonki1207.floflow.worker.listener;

import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import io.github.yoonki1207.floflow.common.UploadValidationResult;
import io.github.yoonki1207.floflow.worker.service.UploadValidationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * Takes validation requests off the queue, checks each file, and sends the verdict back. The
 * worker has no database access; the api records the verdict.
 */
@Component
public class UploadValidationRequestListener {

    private static final Logger log = LoggerFactory.getLogger(UploadValidationRequestListener.class);

    private final UploadValidationService validationService;
    private final RabbitTemplate rabbitTemplate;

    public UploadValidationRequestListener(UploadValidationService validationService, RabbitTemplate rabbitTemplate) {
        this.validationService = validationService;
        this.rabbitTemplate = rabbitTemplate;
    }

    @RabbitListener(queues = UploadQueues.VALIDATION_REQUESTS)
    public void onRequest(UploadValidationRequest request) {
        UploadValidationResult result = validationService.validate(request);
        log.info("Upload {} is {}", request.uploadId(), result.valid() ? "valid" : "rejected: " + result.reason());

        rabbitTemplate.convertAndSend(UploadQueues.VALIDATION_RESULTS, result);
    }

}
