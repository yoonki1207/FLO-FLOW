package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.api.config.IngestProperties;
import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.IngestBatch;
import io.github.yoonki1207.floflow.api.domain.IngestBatchRelease;
import io.github.yoonki1207.floflow.api.domain.IngestBatchReleaseStatus;
import io.github.yoonki1207.floflow.api.domain.Release;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery;
import io.github.yoonki1207.floflow.api.repository.IngestBatchReleaseRepository;
import io.github.yoonki1207.floflow.api.repository.IngestBatchRepository;
import io.github.yoonki1207.floflow.api.service.UploadService.StoredOriginal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class IngestReleaseServiceTests {

    private static final UUID DISTRIBUTOR_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");

    /** The release folder "album-a" of the batch "batch-1". */
    private static final String FOLDER = DISTRIBUTOR_ID + "/batch-1/album-a/";

    private static final DeliveredFile.InBucket AUDIO = new DeliveredFile.InBucket(
            "ingest", FOLDER + "resources/01.flac", "01.flac", 4_096, "etag-01");

    // Stand-ins that record calls instead of talking to real storage or a database. The
    // checks and the storing of a delivery are ReleaseService's, so that is a stand-in too:
    // these tests are about what happens around it.
    private final IngestBucket bucket = mock(IngestBucket.class);
    private final IngestBatchRepository batchRepository = mock(IngestBatchRepository.class);
    private final IngestBatchReleaseRepository releaseRepository = mock(IngestBatchReleaseRepository.class);
    private final ReleaseService releaseService = mock(ReleaseService.class);
    private final IngestBatchService batchService = mock(IngestBatchService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final IngestReleaseService service = new IngestReleaseService(
            bucket, new IngestProperties("ingest", 30, "arn:minio:sqs::INGEST:amqp", DataSize.ofMegabytes(1)),
            batchRepository, releaseRepository, releaseService, batchService, JsonMapper.builder().build(),
            new TransactionTemplate(transactionManager));

    private final IngestBatch batch = new IngestBatch(UUID.randomUUID(), DISTRIBUTOR_ID, "batch-1", Instant.now());
    private final IngestBatchRelease folder = new IngestBatchRelease(UUID.randomUUID(), batch.getId(), "album-a");

    @BeforeEach
    void theFolderWaitsAndHoldsADescriptionAndOneAudioFile() {
        when(releaseRepository.findById(folder.getId())).thenReturn(Optional.of(folder));
        when(batchRepository.findById(batch.getId())).thenReturn(Optional.of(batch));
        when(bucket.readJson(FOLDER + "release.json"))
                .thenReturn("{\"distributorReleaseId\": \"A-1001\"}".getBytes(StandardCharsets.UTF_8));
        when(bucket.files(FOLDER + "resources/")).thenReturn(List.of(AUDIO));
    }

    @Test
    void takesInAFolderThatWaits() {
        ReleaseService.StoredFiles originals = new ReleaseService.StoredFiles(List.of(
                new StoredOriginal(UUID.randomUUID(), "01.flac", AudioFormat.FLAC, 4_096)), null);
        Release release = mock(Release.class);
        UUID releaseId = UUID.randomUUID();
        when(release.getId()).thenReturn(releaseId);
        when(releaseService.checkAndStore(eq(DISTRIBUTOR_ID), any(), eq(List.of(AUDIO)))).thenReturn(originals);
        when(releaseService.record(eq(DISTRIBUTOR_ID), any(), eq(originals)))
                .thenReturn(new ReleaseService.Stored(release, List.of(), List.of(), List.of(), null));

        service.process(folder.getId());

        // The description that was read is the one that is checked and then recorded.
        ArgumentCaptor<ReleaseDelivery> checked = ArgumentCaptor.forClass(ReleaseDelivery.class);
        ArgumentCaptor<ReleaseDelivery> recorded = ArgumentCaptor.forClass(ReleaseDelivery.class);
        verify(releaseService).checkAndStore(eq(DISTRIBUTOR_ID), checked.capture(), any());
        verify(releaseService).record(eq(DISTRIBUTOR_ID), recorded.capture(), any());
        assertThat(checked.getValue().distributorReleaseId()).isEqualTo("A-1001");
        assertThat(recorded.getValue()).isSameAs(checked.getValue());

        assertThat(folder.getStatus()).isEqualTo(IngestBatchReleaseStatus.ACCEPTED);
        assertThat(folder.getReleaseId()).isEqualTo(releaseId);
        assertThat(folder.getFinishedAt()).isNotNull();
    }

    @Test
    void savesTheReleaseAndTheFoldersStatusInOneTransactionAfterStoringTheFiles() {
        when(releaseService.checkAndStore(any(), any(), any())).thenReturn(new ReleaseService.StoredFiles(List.of(), null));
        when(releaseService.record(any(), any(), any()))
                .thenReturn(new ReleaseService.Stored(mock(Release.class), List.of(), List.of(), List.of(), null));

        service.process(folder.getId());

        // The files first, outside the transaction; then the rows and the status inside one;
        // and only then is the batch looked at.
        InOrder order = inOrder(releaseService, transactionManager, releaseRepository, batchService);
        order.verify(releaseService).checkAndStore(any(), any(), any());
        order.verify(transactionManager).getTransaction(any());
        order.verify(releaseService).record(any(), any(), any());
        order.verify(releaseRepository).save(folder);
        order.verify(transactionManager).commit(any());
        order.verify(batchService).finishIfDone(batch.getId());
    }

    @Test
    void skipsAFolderThatNoLongerWaitsButStillLooksAtItsBatch() {
        folder.accept(UUID.randomUUID(), Instant.now());

        service.process(folder.getId());

        // The first time may have stopped right after the folder was stored, before the batch
        // was finished. The request came again for that reason.
        verify(batchService).finishIfDone(batch.getId());
        verifyNoInteractions(bucket, releaseService, transactionManager);
        verify(releaseRepository, never()).save(any());
    }

    @Test
    void ignoresARequestForAFolderThatDoesNotExist() {
        UUID unknown = UUID.randomUUID();
        when(releaseRepository.findById(unknown)).thenReturn(Optional.empty());

        service.process(unknown);

        verifyNoInteractions(bucket, releaseService, batchService);
    }

    @Test
    void rejectsAFolderWhoseDescriptionIsMissing() {
        when(bucket.readJson(FOLDER + "release.json")).thenThrow(
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "release.json was not found."));

        service.process(folder.getId());

        assertRejected("release.json was not found.");
        verifyNoInteractions(releaseService);
    }

    @Test
    void rejectsAFolderWhoseDescriptionCannotBeRead() {
        when(bucket.readJson(FOLDER + "release.json"))
                .thenReturn("{\"distributorReleaseId\": ".getBytes(StandardCharsets.UTF_8));

        service.process(folder.getId());

        assertThat(folder.getStatus()).isEqualTo(IngestBatchReleaseStatus.REJECTED);
        assertThat(folder.getReason()).startsWith("release.json could not be read: ");
        verifyNoInteractions(releaseService);
    }

    @Test
    void rejectsAFolderWhoseDescriptionIsTheJsonValueNull() {
        // Valid JSON, but the mapper reads it as no object at all instead of failing.
        when(bucket.readJson(FOLDER + "release.json")).thenReturn("null".getBytes(StandardCharsets.UTF_8));

        service.process(folder.getId());

        assertRejected("release.json must be a JSON object, not null.");
        verifyNoInteractions(releaseService);
    }

    @Test
    void rejectsAFolderWithAnEmptyAudioFile() {
        when(bucket.files(FOLDER + "resources/")).thenReturn(List.of(
                AUDIO, new DeliveredFile.InBucket("ingest", FOLDER + "resources/02.flac", "02.flac", 0, "etag-02")));

        service.process(folder.getId());

        assertRejected("File 02.flac is empty or larger than 1 MB.");
        // It did not get as far as the checks that read or copy a file.
        verifyNoInteractions(releaseService);
    }

    @Test
    void rejectsAFolderWithAnAudioFileOverTheSizeLimit() {
        // One byte more than the 1 MB these tests allow.
        when(bucket.files(FOLDER + "resources/")).thenReturn(List.of(
                new DeliveredFile.InBucket("ingest", FOLDER + "resources/big.wav", "big.wav",
                        1024 * 1024 + 1, "etag-big")));

        service.process(folder.getId());

        assertRejected("File big.wav is empty or larger than 1 MB.");
        verifyNoInteractions(releaseService);
    }

    @Test
    void rejectsAFolderTheSharedChecksRefuseWithTheirReason() {
        when(releaseService.checkAndStore(any(), any(), any())).thenThrow(new ResponseStatusException(
                HttpStatus.CONFLICT, "This distributor already delivered a release with the distributorReleaseId A-1001."));

        service.process(folder.getId());

        assertRejected("This distributor already delivered a release with the distributorReleaseId A-1001.");
        verify(releaseService, never()).record(any(), any(), any());
    }

    @Test
    void leavesAFolderWaitingWhenSomethingOtherThanTheDeliveryFails() {
        when(releaseService.checkAndStore(any(), any(), any())).thenThrow(new IllegalStateException("storage is down"));

        // The exception leaves the listener too, so RabbitMQ delivers the request again.
        assertThatThrownBy(() -> service.process(folder.getId())).isInstanceOf(IllegalStateException.class);

        assertThat(folder.getStatus()).isEqualTo(IngestBatchReleaseStatus.PENDING);
        verify(releaseRepository, never()).save(any());
        verifyNoInteractions(batchService);
    }

    @Test
    void marksAFolderFailedOnlyIfItStillWaitsAndThenLooksAtItsBatch() {
        when(releaseRepository.failIfPending(eq(folder.getId()), any(), any())).thenReturn(1);

        service.markFailed(folder.getId());

        // One UPDATE that checks the status itself, not a read followed by a save.
        verify(releaseRepository).failIfPending(
                eq(folder.getId()), eq(IngestReleaseService.FAILED_REASON), any(Instant.class));
        verify(releaseRepository, never()).save(any());
        verify(batchService).finishIfDone(batch.getId());
    }

    @Test
    void looksAtTheBatchEvenWhenTheFailedRequestsFolderNoLongerWaits() {
        when(releaseRepository.failIfPending(eq(folder.getId()), any(), any())).thenReturn(0);

        service.markFailed(folder.getId());

        verify(batchService).finishIfDone(batch.getId());
    }

    /** The folder was saved as REJECTED with this reason, and its batch was looked at. */
    private void assertRejected(String reason) {
        assertThat(folder.getStatus()).isEqualTo(IngestBatchReleaseStatus.REJECTED);
        assertThat(folder.getReason()).isEqualTo(reason);
        assertThat(folder.getReleaseId()).isNull();
        verify(releaseRepository).save(folder);
        verify(batchService).finishIfDone(batch.getId());
        verifyNoInteractions(transactionManager);
    }

}
