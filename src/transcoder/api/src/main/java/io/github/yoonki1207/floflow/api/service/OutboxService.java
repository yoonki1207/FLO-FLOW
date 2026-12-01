package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.domain.OutboxMessage;
import io.github.yoonki1207.floflow.api.repository.OutboxMessageRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records messages to send instead of sending them. The row is written in the caller's
 * transaction, so it is saved if and only if the caller's own changes are. {@link OutboxRelay}
 * publishes it later.
 */
@Service
public class OutboxService {

    private final OutboxMessageRepository repository;
    private final MessageConverter messageConverter;

    public OutboxService(OutboxMessageRepository repository, MessageConverter messageConverter) {
        this.repository = repository;
        this.messageConverter = messageConverter;
    }

    /**
     * Queues a message for the given queue. MANDATORY makes a call outside a transaction fail
     * at once, because that call would lose the guarantee this class exists for.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(String destination, Object payload) {
        // The same converter the relay's consumers read with, so the JSON matches what they expect.
        byte[] body = messageConverter.toMessage(payload, new MessageProperties()).getBody();
        repository.save(new OutboxMessage(
                destination, payload.getClass().getName(), new String(body, StandardCharsets.UTF_8), Instant.now()));
    }

}
