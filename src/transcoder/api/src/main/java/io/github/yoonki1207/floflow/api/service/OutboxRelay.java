package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.domain.OutboxMessage;
import io.github.yoonki1207.floflow.api.repository.OutboxMessageRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Publishes outbox messages to RabbitMQ. A message is marked published only after the broker
 * confirms it has the message and a queue accepted it. Anything short of that leaves the row
 * unpublished, and the next run sends it again.
 *
 * <p>So a message is delivered at least once and occasionally twice (when the app stops between
 * the confirm and marking the row). Consumers must handle a repeat.
 */
@Service
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    /** The header the JSON converter reads to know which class to build. */
    static final String TYPE_ID_HEADER = "__TypeId__";
    private static final long CONFIRM_TIMEOUT_SECONDS = 5;

    private final OutboxMessageRepository repository;
    private final RabbitTemplate rabbitTemplate;
    private volatile boolean brokerUnreachable;

    public OutboxRelay(OutboxMessageRepository repository, RabbitTemplate rabbitTemplate) {
        this.repository = repository;
        this.rabbitTemplate = rabbitTemplate;
    }

    /**
     * Sends the oldest unpublished messages. Runs on a timer; the delay counts from the end of
     * the previous run, so runs never overlap.
     *
     * @return how many messages were published
     */
    @Scheduled(fixedDelayString = "${outbox.relay.fixed-delay-ms:1000}")
    public int relayPending() {
        int published = 0;
        for (OutboxMessage message : repository.findTop100ByPublishedAtIsNullOrderByIdAsc()) {
            try {
                publish(message);
            } catch (AmqpConnectException e) {
                // The broker is down, so every message would fail the same way. Try again next run.
                if (!brokerUnreachable) {
                    log.warn("RabbitMQ is unreachable; outbox messages wait until it is back ({})", rootCause(e));
                    brokerUnreachable = true;
                }
                break;
            } catch (RuntimeException e) {
                // A problem with this one message (refused, no queue, no confirm in time), or a
                // broker that is still starting up. Others may still go; this one is retried next run.
                log.warn("Outbox message {} to {} was not published: {}", message.getId(), message.getDestination(), rootCause(e));
                continue;
            }
            if (brokerUnreachable) {
                log.info("RabbitMQ is reachable again; sending waiting outbox messages");
                brokerUnreachable = false;
            }
            message.markPublished(Instant.now());
            repository.save(message);
            published++;
        }
        return published;
    }

    /** The innermost cause, which names the real problem; outer wrappers often only say "IOException". */
    private static String rootCause(Throwable e) {
        Throwable cause = NestedExceptionUtils.getMostSpecificCause(e);
        return cause == e ? String.valueOf(e) : e.getMessage() + " <- " + cause;
    }

    /** Sends one message and waits until the broker confirms it. Throws if it did not. */
    private void publish(OutboxMessage outbox) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setContentEncoding(StandardCharsets.UTF_8.name());
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        properties.setMessageId("outbox-" + outbox.getId());
        properties.setHeader(TYPE_ID_HEADER, outbox.getPayloadType());
        Message message = new Message(outbox.getPayload().getBytes(StandardCharsets.UTF_8), properties);

        CorrelationData correlation = new CorrelationData(String.valueOf(outbox.getId()));
        // "" is the default exchange: it delivers to the queue named by the routing key.
        rabbitTemplate.send("", outbox.getDestination(), message, correlation);

        CorrelationData.Confirm confirm;
        try {
            confirm = correlation.getFuture().get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new IllegalStateException("no confirm from the broker within " + CONFIRM_TIMEOUT_SECONDS + " seconds", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("waiting for the confirm failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the confirm", e);
        }
        if (!confirm.ack()) {
            throw new IllegalStateException("the broker refused it: " + confirm.reason());
        }
        // A confirm alone is not enough: the broker also confirms a message no queue took.
        // With mandatory set, such a message comes back, and is attached here before the confirm.
        if (correlation.getReturned() != null) {
            throw new IllegalStateException("no queue accepted it: " + correlation.getReturned().getReplyText());
        }
    }

}
