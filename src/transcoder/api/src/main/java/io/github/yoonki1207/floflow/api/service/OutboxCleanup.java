package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.repository.OutboxMessageRepository;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Deletes outbox messages some time after they were published. Once RabbitMQ has confirmed a
 * message, its row has done its job; keeping it a while only helps someone looking into a
 * recent problem.
 */
@Service
public class OutboxCleanup {

    private static final Logger log = LoggerFactory.getLogger(OutboxCleanup.class);

    private final OutboxMessageRepository repository;
    private final Duration retention;

    public OutboxCleanup(OutboxMessageRepository repository,
            @Value("${outbox.cleanup.retention:7d}") Duration retention) {
        this.repository = repository;
        this.retention = retention;
    }

    /**
     * Deletes the messages published more than the retention period ago. Messages not yet
     * published are never deleted, however old they are.
     *
     * @return how many messages were deleted
     */
    @Scheduled(fixedDelayString = "${outbox.cleanup.delay-ms:3600000}")
    public int deleteOldPublishedMessages() {
        Instant cutoff = Instant.now().minus(retention);
        int deleted = repository.deletePublishedBefore(cutoff);
        if (deleted > 0) {
            log.info("Deleted {} outbox message(s) published before {}", deleted, cutoff);
        }
        return deleted;
    }

}
