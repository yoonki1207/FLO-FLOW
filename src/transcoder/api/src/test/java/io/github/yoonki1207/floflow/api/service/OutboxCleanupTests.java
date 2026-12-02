package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.api.repository.OutboxMessageRepository;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * The database is a stand-in here. ApiApplicationTests runs the DELETE against real MySQL.
 */
class OutboxCleanupTests {

    private static final Duration RETENTION = Duration.ofDays(7);

    private final OutboxMessageRepository repository = mock(OutboxMessageRepository.class);
    private final OutboxCleanup cleanup = new OutboxCleanup(repository, RETENTION);

    @Test
    void deletesMessagesPublishedMoreThanTheRetentionPeriodAgo() {
        when(repository.deletePublishedBefore(any())).thenReturn(3);

        Instant before = Instant.now();
        int deleted = cleanup.deleteOldPublishedMessages();
        Instant after = Instant.now();

        assertThat(deleted).isEqualTo(3);
        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
        verify(repository).deletePublishedBefore(cutoff.capture());
        assertThat(cutoff.getValue()).isBetween(before.minus(RETENTION), after.minus(RETENTION));
    }

}
