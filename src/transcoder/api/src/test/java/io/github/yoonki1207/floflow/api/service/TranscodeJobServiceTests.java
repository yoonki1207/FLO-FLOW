package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.repository.TranscodeJobRepository;
import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.TranscodeRequest;
import io.github.yoonki1207.floflow.common.TranscodeResult;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TranscodeJobServiceTests {

    private static final Instant CREATED_AT = Instant.parse("2026-01-01T00:00:00Z");

    private final TranscodeJobRepository transcodeJobRepository = mock(TranscodeJobRepository.class);
    private final OutboxService outbox = mock(OutboxService.class);
    private final TranscodeJobService service = new TranscodeJobService(transcodeJobRepository, outbox);

    @Test
    void recordsAQueuedJobAndQueuesItsRequest() {
        UUID uploadId = UUID.fromString("11111111-2222-3333-4444-555555555555");
        Upload upload = new Upload(uploadId, "a.flac", AudioFormat.FLAC, 10, CREATED_AT);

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

    @Test
    void marksAJobSucceededWithWhereItsMasterPlaylistIs() {
        TranscodeJob job = storedJob();

        service.applyResult(new TranscodeResult(job.getId(), "hls/u/j/master.m3u8"));

        verify(transcodeJobRepository).save(job);
        assertThat(job.getStatus()).isEqualTo(TranscodeJobStatus.SUCCEEDED);
        assertThat(job.getMasterPlaylistKey()).isEqualTo("hls/u/j/master.m3u8");
    }

    @Test
    void aResultReplacesFailed() {
        // For example, one delivery of the request gave up while another one stored every file.
        TranscodeJob job = storedJob();
        job.fail();

        service.applyResult(new TranscodeResult(job.getId(), "hls/u/j/master.m3u8"));

        assertThat(job.getStatus()).isEqualTo(TranscodeJobStatus.SUCCEEDED);
    }

    @Test
    void ignoresAResultForAnUnknownJob() {
        UUID unknown = UUID.randomUUID();
        when(transcodeJobRepository.findById(unknown)).thenReturn(Optional.empty());

        service.applyResult(new TranscodeResult(unknown, "hls/u/j/master.m3u8"));

        verify(transcodeJobRepository, never()).save(any());
    }

    @Test
    void marksAQueuedJobFailed() {
        TranscodeJob job = storedJob();

        service.markFailed(job.getId());

        verify(transcodeJobRepository).save(job);
        assertThat(job.getStatus()).isEqualTo(TranscodeJobStatus.FAILED);
    }

    @Test
    void keepsASucceededJobWhenAnotherDeliveryGaveUp() {
        TranscodeJob job = storedJob();
        job.succeed("hls/u/j/master.m3u8");

        service.markFailed(job.getId());

        verify(transcodeJobRepository, never()).save(any());
        assertThat(job.getStatus()).isEqualTo(TranscodeJobStatus.SUCCEEDED);
    }

    @Test
    void ignoresAFailedRequestForAnUnknownJob() {
        UUID unknown = UUID.randomUUID();
        when(transcodeJobRepository.findById(unknown)).thenReturn(Optional.empty());

        service.markFailed(unknown);

        verify(transcodeJobRepository, never()).save(any());
    }

    @Test
    void picksTheNewestJobOfEachUpload() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        TranscodeJob older = new TranscodeJob(UUID.randomUUID(), first, CREATED_AT);
        TranscodeJob newer = new TranscodeJob(UUID.randomUUID(), first, CREATED_AT.plusSeconds(60));
        TranscodeJob only = new TranscodeJob(UUID.randomUUID(), second, CREATED_AT);
        List<UUID> uploadIds = List.of(first, second, UUID.randomUUID());
        when(transcodeJobRepository.findByUploadIdIn(uploadIds)).thenReturn(List.of(newer, only, older));

        assertThat(service.latestJobs(uploadIds))
                .hasSize(2)
                .containsEntry(first, newer)
                .containsEntry(second, only);
    }

    private TranscodeJob storedJob() {
        TranscodeJob job = new TranscodeJob(UUID.randomUUID(), UUID.randomUUID(), CREATED_AT);
        when(transcodeJobRepository.findById(job.getId())).thenReturn(Optional.of(job));
        return job;
    }

}
