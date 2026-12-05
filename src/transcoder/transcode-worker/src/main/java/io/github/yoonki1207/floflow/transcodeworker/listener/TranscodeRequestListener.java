package io.github.yoonki1207.floflow.transcodeworker.listener;

import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.TranscodeRequest;
import io.github.yoonki1207.floflow.common.TranscodeResult;
import io.github.yoonki1207.floflow.transcodeworker.service.TranscodeService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * Takes transcode requests off the queue, runs each job, and reports it back. The worker has no
 * database access; the api records the result.
 */
@Component
public class TranscodeRequestListener {

    private static final Logger log = LoggerFactory.getLogger(TranscodeRequestListener.class);

    private static final long CONFIRM_TIMEOUT_SECONDS = 5;

    private final TranscodeService transcodeService;
    private final RabbitTemplate rabbitTemplate;

    public TranscodeRequestListener(TranscodeService transcodeService, RabbitTemplate rabbitTemplate) {
        this.transcodeService = transcodeService;
        this.rabbitTemplate = rabbitTemplate;
    }

    /**
     * Any failure throws, so the request is retried and finally goes to the dead-letter queue.
     * The request is acknowledged only after its result is safely stored in RabbitMQ.
     */
    @RabbitListener(queues = TranscodeQueues.REQUESTS)
    public void onRequest(TranscodeRequest request) {
        TranscodeResult result = transcodeService.transcode(request);
        publish(result);
        log.info("Transcode job {} is done: {}", request.jobId(), result.masterPlaylistKey());
    }

    /**
     * Sends the result and waits until RabbitMQ confirms it stored it in a queue. Otherwise the
     * result could be lost after the files were stored, and the api would never learn the job
     * finished. A repeated job writes the same files and sends the same result, so retrying is
     * safe.
     */
    private void publish(TranscodeResult result) {
        CorrelationData correlation = new CorrelationData(result.jobId().toString());
        rabbitTemplate.convertAndSend(TranscodeQueues.RESULTS, result, correlation);

        CorrelationData.Confirm confirm;
        try {
            confirm = correlation.getFuture().get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new IllegalStateException("No confirm from RabbitMQ within " + CONFIRM_TIMEOUT_SECONDS + " seconds", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Waiting for the confirm failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the confirm", e);
        }
        if (!confirm.ack()) {
            throw new IllegalStateException("RabbitMQ refused the result: " + confirm.reason());
        }
        // RabbitMQ also confirms a message that no queue took, for example after the results
        // queue was deleted. With mandatory set, such a message comes back, and is attached here
        // before the confirm arrives.
        if (correlation.getReturned() != null) {
            throw new IllegalStateException("No queue took the result: " + correlation.getReturned().getReplyText());
        }
    }

}
