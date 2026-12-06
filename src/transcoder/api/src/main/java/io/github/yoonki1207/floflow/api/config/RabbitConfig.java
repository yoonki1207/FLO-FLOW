package io.github.yoonki1207.floflow.api.config;

import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.UploadQueues;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    // Spring creates each queue on the broker if it is missing. The worker declares the same
    // four validation queues, so it does not matter which app starts first. The declarations must
    // match the worker's exactly: RabbitMQ refuses a queue that is declared twice with different
    // settings, and it cannot change the settings of a queue that already exists.
    //
    // The api declares the transcode queues as well, although only the transcode-worker reads
    // them. The outbox relay publishes with mandatory set, so a request sent before any app had
    // created the queue would come back and stay unsent. The transcode-worker must declare them
    // with the same settings.

    @Bean
    Queue validationRequestsQueue() {
        return withDeadLetterQueue(UploadQueues.VALIDATION_REQUESTS, UploadQueues.VALIDATION_REQUESTS_DLQ);
    }

    @Bean
    Queue validationRequestsDeadLetterQueue() {
        return QueueBuilder.durable(UploadQueues.VALIDATION_REQUESTS_DLQ).build();
    }

    @Bean
    Queue validationResultsQueue() {
        return withDeadLetterQueue(UploadQueues.VALIDATION_RESULTS, UploadQueues.VALIDATION_RESULTS_DLQ);
    }

    @Bean
    Queue validationResultsDeadLetterQueue() {
        return QueueBuilder.durable(UploadQueues.VALIDATION_RESULTS_DLQ).build();
    }

    @Bean
    Queue transcodeRequestsQueue() {
        return withDeadLetterQueue(TranscodeQueues.REQUESTS, TranscodeQueues.REQUESTS_DLQ);
    }

    @Bean
    Queue transcodeRequestsDeadLetterQueue() {
        return QueueBuilder.durable(TranscodeQueues.REQUESTS_DLQ).build();
    }

    /** Sends and reads message bodies as JSON instead of Java's own binary format. */
    @Bean
    MessageConverter messageConverter() {
        return new JacksonJsonMessageConverter();
    }

    /**
     * A queue whose rejected messages RabbitMQ moves to the given dead-letter queue instead of
     * dropping them. "" is the default exchange, which delivers a message straight to the queue
     * named by its routing key.
     */
    private static Queue withDeadLetterQueue(String queue, String deadLetterQueue) {
        return QueueBuilder.durable(queue)
                .deadLetterExchange("")
                .deadLetterRoutingKey(deadLetterQueue)
                .build();
    }

}
