package io.github.yoonki1207.floflow.api.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * A message waiting to be published to RabbitMQ. One row in the {@code outbox_messages} table.
 */
@Entity
@Table(name = "outbox_messages")
public class OutboxMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The queue the message goes to. */
    private String destination;

    /** The Java class of the payload, so the consumer can read the JSON back into it. */
    private String payloadType;

    /** The message body, as JSON. */
    @Column(length = 4000)
    private String payload;

    private Instant createdAt;

    /** When the broker confirmed the message, or null while it still has to be sent. */
    private Instant publishedAt;

    /** JPA needs a no-argument constructor to build objects from rows. */
    protected OutboxMessage() {
    }

    public OutboxMessage(String destination, String payloadType, String payload, Instant createdAt) {
        this.destination = destination;
        this.payloadType = payloadType;
        this.payload = payload;
        this.createdAt = createdAt;
    }

    public void markPublished(Instant at) {
        this.publishedAt = at;
    }

    public Long getId() {
        return id;
    }

    public String getDestination() {
        return destination;
    }

    public String getPayloadType() {
        return payloadType;
    }

    public String getPayload() {
        return payload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

}
