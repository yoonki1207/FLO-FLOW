package io.github.yoonki1207.floflow.worker.config;

import io.github.yoonki1207.floflow.common.UploadQueues;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    // Spring creates each queue on the broker if it is missing. The api declares the same two
    // queues, so it does not matter which app starts first.

    @Bean
    Queue validationRequestsQueue() {
        return new Queue(UploadQueues.VALIDATION_REQUESTS);
    }

    @Bean
    Queue validationResultsQueue() {
        return new Queue(UploadQueues.VALIDATION_RESULTS);
    }

    /** Sends and reads message bodies as JSON instead of Java's own binary format. */
    @Bean
    MessageConverter messageConverter() {
        return new JacksonJsonMessageConverter();
    }

}
