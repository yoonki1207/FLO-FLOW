package io.github.yoonki1207.floflow.worker.listener;

import io.github.yoonki1207.floflow.common.CoverQueues;
import io.github.yoonki1207.floflow.common.CoverRequest;
import io.github.yoonki1207.floflow.common.CoverResult;
import io.github.yoonki1207.floflow.worker.service.CoverService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

@Component
public class CoverRequestListener {

    private static final Logger log = LoggerFactory.getLogger(CoverRequestListener.class);

    private final CoverService coverService;
    private final RabbitTemplate rabbitTemplate;

    public CoverRequestListener(CoverService coverService, RabbitTemplate rabbitTemplate) {
        this.coverService = coverService;
        this.rabbitTemplate = rabbitTemplate;
    }

    /** A storage or publish failure retries the request, eventually sending it to the request DLQ. */
    @RabbitListener(queues = CoverQueues.REQUESTS)
    public void onRequest(CoverRequest request) {
        CoverResult result = coverService.process(request);
        CorrelationData correlation = new CorrelationData();
        rabbitTemplate.convertAndSend(CoverQueues.RESULTS, result, correlation);
        try {
            CorrelationData.Confirm confirm = correlation.getFuture().get(5, TimeUnit.SECONDS);
            if (!confirm.ack()) {
                throw new IllegalStateException("RabbitMQ refused the cover result: " + confirm.reason());
            }
            // RabbitMQ confirms unroutable messages too. With mandatory delivery the return
            // is attached before the confirm arrives.
            if (correlation.getReturned() != null) {
                throw new IllegalStateException("No queue took the cover result");
            }
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("No confirmation for the cover result", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for confirmation", e);
        }
        log.info("Cover {} is {}", request.coverId(), result.status());
    }

}
