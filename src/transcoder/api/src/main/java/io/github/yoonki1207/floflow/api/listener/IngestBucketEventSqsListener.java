package io.github.yoonki1207.floflow.api.listener;

import io.github.yoonki1207.floflow.api.dto.BucketEvent;
import io.github.yoonki1207.floflow.api.service.IngestBatchService;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import tools.jackson.databind.json.JsonMapper;

/**
 * Receives the storage's word that a batch's signal file was uploaded to the ingest bucket, on
 * AWS. There S3 sends the bucket's events to an SQS queue; locally MinIO sends them to RabbitMQ
 * and {@link IngestBucketEventListener} receives them. Runs only when
 * {@code ingest.events-queue-url} is set.
 *
 * <p>SQS does not push messages to a consumer. A thread of its own asks the queue in a loop, and
 * each ask waits up to {@link #WAIT} for a message to arrive (long polling). SQS hides a message
 * it handed out from other askers for the queue's visibility timeout. The message is deleted once
 * it has been handled. One whose handling failed is left alone: it shows up again after the
 * timeout, and after the queue's maximum number of receives SQS moves it to the queue's
 * dead-letter queue.
 */
@Component
@ConditionalOnProperty(prefix = "ingest", name = "events-queue-url")
public class IngestBucketEventSqsListener implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(IngestBucketEventSqsListener.class);

    /** How long one ask waits for a message. SQS allows up to 20 seconds. */
    static final Duration WAIT = Duration.ofSeconds(10);

    /** How long to wait before asking again after an ask failed, for example while SQS is unreachable. */
    private static final Duration PAUSE_AFTER_FAILURE = Duration.ofSeconds(5);

    private final SqsClient sqsClient;
    private final String queueUrl;
    private final JsonMapper jsonMapper;
    private final IngestBatchService ingestBatchService;

    private volatile boolean running;
    private Thread thread;

    public IngestBucketEventSqsListener(SqsClient sqsClient, @Value("${ingest.events-queue-url}") String queueUrl,
            JsonMapper jsonMapper, IngestBatchService ingestBatchService) {
        this.sqsClient = sqsClient;
        this.queueUrl = queueUrl;
        this.jsonMapper = jsonMapper;
        this.ingestBatchService = ingestBatchService;
    }

    @Override
    public void start() {
        running = true;
        thread = Thread.ofPlatform().name("ingest-sqs-listener").start(this::receiveUntilStopped);
    }

    /**
     * Lets the thread finish the ask under way and the messages it brought, so it does not use the
     * database after the app closed it. That takes at most {@link #WAIT} plus their handling.
     */
    @Override
    public void stop() {
        running = false;
        try {
            thread.join(WAIT.plusSeconds(5));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void receiveUntilStopped() {
        while (running) {
            try {
                receiveOnce().forEach(this::handle);
            } catch (RuntimeException e) {
                log.warn("Could not receive from {}; asking again in {}", queueUrl, PAUSE_AFTER_FAILURE, e);
                try {
                    Thread.sleep(PAUSE_AFTER_FAILURE);
                } catch (InterruptedException interrupted) {
                    return;
                }
            }
        }
    }

    List<Message> receiveOnce() {
        return sqsClient.receiveMessage(ReceiveMessageRequest.builder()
                        .queueUrl(queueUrl)
                        .waitTimeSeconds((int) WAIT.toSeconds())
                        .maxNumberOfMessages(10)
                        .build())
                .messages();
    }

    /** Hands the event's files to the ingest, then deletes the message. */
    void handle(Message message) {
        try {
            BucketEvent event = jsonMapper.readValue(message.body(), BucketEvent.class);
            // The test message S3 sends when the api sets the bucket's event settings has no files.
            event.paths().forEach(ingestBatchService::onSignal);
            sqsClient.deleteMessage(DeleteMessageRequest.builder()
                    .queueUrl(queueUrl)
                    .receiptHandle(message.receiptHandle())
                    .build());
        } catch (RuntimeException e) {
            log.warn("Could not handle message {} from {}; SQS hands it out again after the visibility timeout",
                    message.messageId(), queueUrl, e);
        }
    }

}
