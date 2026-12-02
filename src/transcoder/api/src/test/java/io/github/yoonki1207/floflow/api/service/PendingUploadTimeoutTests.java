package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * The database is a stand-in here. ApiApplicationTests runs the UPDATE against real MySQL.
 */
class PendingUploadTimeoutTests {

    private static final Duration DEADLINE = Duration.ofMinutes(10);

    private final UploadRepository uploadRepository = mock(UploadRepository.class);
    private final PendingUploadTimeout timeout = new PendingUploadTimeout(uploadRepository, DEADLINE);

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

}
