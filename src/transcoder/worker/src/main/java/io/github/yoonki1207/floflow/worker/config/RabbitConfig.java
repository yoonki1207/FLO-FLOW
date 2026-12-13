package io.github.yoonki1207.floflow.worker.config;

import io.github.yoonki1207.floflow.common.CoverQueues;
import io.github.yoonki1207.floflow.common.UploadQueues;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    // Spring creates each queue on the broker if it is missing. The api declares the same
    // queues, so it does not matter which app starts first. The declarations must match the
    // api's exactly: RabbitMQ refuses a queue that is declared twice with different settings,
    // and it cannot change the settings of a queue that already exists.
    //
    // The worker declares the dead-letter queues too. RabbitMQ silently drops a message whose
    // dead-letter queue does not exist yet, so they must be there even if the api never started.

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
    Queue coverRequestsQueue() {
        return withDeadLetterQueue(CoverQueues.REQUESTS, CoverQueues.REQUESTS_DLQ);
    }

    @Bean
    Queue coverRequestsDeadLetterQueue() {
        return QueueBuilder.durable(CoverQueues.REQUESTS_DLQ).build();
    }

    @Bean
    Queue coverResultsQueue() {
        return withDeadLetterQueue(CoverQueues.RESULTS, CoverQueues.RESULTS_DLQ);
    }

    @Bean
    Queue coverResultsDeadLetterQueue() {
        return QueueBuilder.durable(CoverQueues.RESULTS_DLQ).build();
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
