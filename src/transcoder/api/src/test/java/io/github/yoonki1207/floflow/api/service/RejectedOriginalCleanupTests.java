package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Storage and the database are stand-ins here. ApiApplicationTests runs against real MinIO and MySQL.
 */
class RejectedOriginalCleanupTests {

    private static final Duration RETENTION = Duration.ofDays(365);

    private final UploadRepository uploadRepository = mock(UploadRepository.class);
    private final S3Client s3Client = mock(S3Client.class);
    private final RejectedOriginalCleanup cleanup = new RejectedOriginalCleanup(
            uploadRepository, s3Client, new S3Properties(null, null, null, null, "test-bucket"), RETENTION);

    private final Upload rejected = rejected(AudioFormat.FLAC);

    @Test
    void looksForRejectedUploadsOlderThanTheRetentionPeriod() {
        Instant before = Instant.now();
        cleanup.deleteExpiredOriginals();
        Instant after = Instant.now();

        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
        verify(uploadRepository).findTop100ByStatusAndCreatedAtBeforeAndOriginalDeletedAtIsNullOrderByCreatedAtAsc(
                eq(UploadStatus.REJECTED), cutoff.capture());
        assertThat(cutoff.getValue()).isBetween(before.minus(RETENTION), after.minus(RETENTION));
    }

    @Test
    void deletesTheFileFirstAndRecordsItSecond() {
        expired(rejected);

        int deleted = cleanup.deleteExpiredOriginals();

        assertThat(deleted).isEqualTo(1);
        ArgumentCaptor<DeleteObjectRequest> request = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        InOrder order = inOrder(s3Client, uploadRepository);
        order.verify(s3Client).deleteObject(request.capture());
        order.verify(uploadRepository).markOriginalDeleted(eq(rejected.getId()), any(Instant.class));
        assertThat(request.getValue().bucket()).isEqualTo("test-bucket");
        assertThat(request.getValue().key()).isEqualTo("originals/" + rejected.getId() + ".flac");
    }

    @Test
    void recordsNothingWhenStorageFails() {
        expired(rejected);
        when(s3Client.deleteObject(any(DeleteObjectRequest.class)))
                .thenThrow(S3Exception.builder().message("storage is down").build());

        assertThatThrownBy(cleanup::deleteExpiredOriginals).isInstanceOf(S3Exception.class);

        // The row still says the file is stored, so the next run tries again.
        verify(uploadRepository, never()).markOriginalDeleted(any(), any());
    }

    private void expired(Upload... uploads) {
        when(uploadRepository.findTop100ByStatusAndCreatedAtBeforeAndOriginalDeletedAtIsNullOrderByCreatedAtAsc(any(), any()))
                .thenReturn(List.of(uploads));
    }

    private static Upload rejected(AudioFormat format) {
        Upload upload = new Upload(UUID.randomUUID(), "a." + format.extension(), format, 10, Instant.parse("2020-01-01T00:00:00Z"));
        upload.reject("Not PCM.");
        return upload;
    }

}
