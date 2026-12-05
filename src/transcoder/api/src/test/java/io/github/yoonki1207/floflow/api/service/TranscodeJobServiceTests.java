package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.repository.TranscodeJobRepository;
import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.TranscodeRequest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TranscodeJobServiceTests {

    private final TranscodeJobRepository transcodeJobRepository = mock(TranscodeJobRepository.class);
    private final OutboxService outbox = mock(OutboxService.class);
    private final TranscodeJobService service = new TranscodeJobService(transcodeJobRepository, outbox);

    @Test
    void recordsAQueuedJobAndQueuesItsRequest() {
        UUID uploadId = UUID.fromString("11111111-2222-3333-4444-555555555555");
        Upload upload = new Upload(uploadId, "a.flac", AudioFormat.FLAC, 10, Instant.parse("2026-01-01T00:00:00Z"));

        service.start(upload);

        ArgumentCaptor<TranscodeJob> saved = ArgumentCaptor.forClass(TranscodeJob.class);
        verify(transcodeJobRepository).save(saved.capture());
        TranscodeJob job = saved.getValue();
        assertThat(job.getId()).isNotNull();
        assertThat(job.getUploadId()).isEqualTo(uploadId);
        assertThat(job.getStatus()).isEqualTo(TranscodeJobStatus.QUEUED);
        assertThat(job.getCreatedAt()).isNotNull();

        verify(outbox).enqueue(TranscodeQueues.REQUESTS, new TranscodeRequest(
                job.getId(),
                uploadId,
                "originals/11111111-2222-3333-4444-555555555555.flac",
                "hls/11111111-2222-3333-4444-555555555555/" + job.getId() + "/"));
    }

}
