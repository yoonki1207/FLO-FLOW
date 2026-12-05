package io.github.yoonki1207.floflow.transcodeworker.config;

import io.github.yoonki1207.floflow.common.TranscodeQueues;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    // Spring creates each queue on the broker if it is missing. The api declares the two request
    // queues too, so it does not matter which app starts first, and the declarations must match
    // exactly: RabbitMQ refuses a queue that is declared twice with different settings, and it
    // cannot change the settings of a queue that already exists. The api does not read results
    // yet; when it does, it must declare the two result queues the same way.
    //
    // The result queues must exist before a result is sent: results go out with mandatory set, so
    // one sent to a missing queue comes back and the job is retried. The dead-letter queues are
    // declared here too. RabbitMQ silently drops a message whose dead-letter queue does not exist
    // yet, so they must be there even if the api never started.

    @Bean
    Queue transcodeRequestsQueue() {
        return withDeadLetterQueue(TranscodeQueues.REQUESTS, TranscodeQueues.REQUESTS_DLQ);
    }

    @Bean
    Queue transcodeRequestsDeadLetterQueue() {
        return QueueBuilder.durable(TranscodeQueues.REQUESTS_DLQ).build();
    }

    @Bean
    Queue transcodeResultsQueue() {
        return withDeadLetterQueue(TranscodeQueues.RESULTS, TranscodeQueues.RESULTS_DLQ);
    }

    @Bean
    Queue transcodeResultsDeadLetterQueue() {
        return QueueBuilder.durable(TranscodeQueues.RESULTS_DLQ).build();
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
