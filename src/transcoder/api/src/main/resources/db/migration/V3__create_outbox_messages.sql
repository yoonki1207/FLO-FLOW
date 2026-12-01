-- Messages the api has decided to send, written in the same transaction as the change that
-- caused them. A relay publishes each one to RabbitMQ and sets published_at once the broker
-- confirms it. A row with published_at NULL is still waiting to be sent.
CREATE TABLE outbox_messages (
    id           BIGINT        NOT NULL AUTO_INCREMENT,
    destination  VARCHAR(200)  NOT NULL,
    payload_type VARCHAR(300)  NOT NULL,
    payload      VARCHAR(4000) NOT NULL,
    created_at   DATETIME(6)   NOT NULL,
    published_at DATETIME(6)   NULL,
    PRIMARY KEY (id),
    INDEX idx_outbox_messages_unpublished (published_at, id)
);
