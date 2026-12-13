package io.github.yoonki1207.floflow.api.config;

import io.github.yoonki1207.floflow.common.CoverQueues;
import io.github.yoonki1207.floflow.common.IngestQueues;
import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.UploadQueues;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.FanoutExchange;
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
    // The transcode-worker declares the same four transcode queues, with the same settings. The
    // api needs the request queue even before the transcode-worker first starts: the outbox relay
    // publishes with mandatory set, so a request sent before the queue existed would come back
    // and stay unsent.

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

    // The ingest queues are used by the api alone. MinIO publishes bucket events to an exchange
    // with a name, not to a queue, so that exchange and a binding are declared here too. MinIO
    // also declares the exchange, each time it publishes, as a durable fanout exchange (the
    // MINIO_NOTIFY_AMQP_* settings in compose.yaml). FanoutExchange's defaults are the same, and
    // they have to stay the same: RabbitMQ refuses a second declaration that differs.

    @Bean
    FanoutExchange bucketEventsExchange() {
        return new FanoutExchange(IngestQueues.BUCKET_EVENTS);
    }

    @Bean
    Queue bucketEventsQueue() {
        return withDeadLetterQueue(IngestQueues.BUCKET_EVENTS, IngestQueues.BUCKET_EVENTS_DLQ);
    }

    @Bean
    Queue bucketEventsDeadLetterQueue() {
        return QueueBuilder.durable(IngestQueues.BUCKET_EVENTS_DLQ).build();
    }

    /** A fanout exchange hands every message to every queue bound to it; this is the one queue. */
    @Bean
    Binding bucketEventsBinding() {
        return BindingBuilder.bind(bucketEventsQueue()).to(bucketEventsExchange());
    }

    @Bean
    Queue ingestReleaseRequestsQueue() {
        return withDeadLetterQueue(IngestQueues.RELEASE_REQUESTS, IngestQueues.RELEASE_REQUESTS_DLQ);
    }

    @Bean
    Queue ingestReleaseRequestsDeadLetterQueue() {
        return QueueBuilder.durable(IngestQueues.RELEASE_REQUESTS_DLQ).build();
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
