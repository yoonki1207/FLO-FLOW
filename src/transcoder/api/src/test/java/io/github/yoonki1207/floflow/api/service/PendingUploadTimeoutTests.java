package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The database and the outbox are stand-ins here. ApiApplicationTests runs the same steps
 * against real MySQL and RabbitMQ.
 */
class PendingUploadTimeoutTests {

    private static final Duration REQUEST_AGAIN_AFTER = Duration.ofMinutes(10);
    private static final Duration DEADLINE = Duration.ofMinutes(30);

    private final UploadRepository uploadRepository = mock(UploadRepository.class);
    private final OutboxService outbox = mock(OutboxService.class);
    private final PendingUploadTimeout timeout = new PendingUploadTimeout(uploadRepository, outbox,
            new TransactionTemplate(mock(PlatformTransactionManager.class)), REQUEST_AGAIN_AFTER, DEADLINE);

    @Test
    void failsUploadsCreatedMoreThanTheDeadlineAgo() {
        when(uploadRepository.failPendingCreatedBefore(any(), any())).thenReturn(2);

        Instant before = Instant.now();
        int failed = timeout.failOverdueUploads();
        Instant after = Instant.now();

        assertThat(failed).isEqualTo(2);
        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
        verify(uploadRepository).failPendingCreatedBefore(cutoff.capture(), eq(PendingUploadTimeout.TIMED_OUT_REASON));
        // The cutoff is "now minus the deadline", taken at some moment during the call.
        assertThat(cutoff.getValue()).isBetween(before.minus(DEADLINE), after.minus(DEADLINE));
    }

    @Test
    void asksAgainAboutPendingUploadsWhoseLastRequestIsOld() {
        Upload waiting = new Upload(UUID.randomUUID(), "waiting.flac", AudioFormat.FLAC, 10, Instant.now());
        when(uploadRepository.findByStatusAndValidationRequestedAtBefore(any(), any())).thenReturn(List.of(waiting));

        Instant before = Instant.now();
        int asked = timeout.requestValidationAgain();
        Instant after = Instant.now();

        assertThat(asked).isEqualTo(1);
        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
        verify(uploadRepository).findByStatusAndValidationRequestedAtBefore(eq(UploadStatus.PENDING), cutoff.capture());
        assertThat(cutoff.getValue()).isBetween(before.minus(REQUEST_AGAIN_AFTER), after.minus(REQUEST_AGAIN_AFTER));
        // The same request the upload sent at first: its id, and where its original is stored.
        verify(outbox).enqueue(UploadQueues.VALIDATION_REQUESTS,
                new UploadValidationRequest(waiting.getId(), "originals/" + waiting.getId() + ".flac"));
        ArgumentCaptor<Instant> requestedAt = ArgumentCaptor.forClass(Instant.class);
        verify(uploadRepository).markValidationRequested(eq(waiting.getId()), requestedAt.capture());
        assertThat(requestedAt.getValue()).isBetween(before, after);
    }

    @Test
    void givesUpOnOverdueUploadsBeforeAskingAgain() {
        when(uploadRepository.findByStatusAndValidationRequestedAtBefore(any(), any())).thenReturn(List.of());

        timeout.checkPendingUploads();

        // In the other order, an upload past the deadline would be asked about and then failed.
        InOrder order = inOrder(uploadRepository);
        order.verify(uploadRepository).failPendingCreatedBefore(any(), any());
        order.verify(uploadRepository).findByStatusAndValidationRequestedAtBefore(any(), any());
    }

}
