package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.jayway.jsonpath.JsonPath;
import io.github.yoonki1207.floflow.api.domain.Distributor;
import io.github.yoonki1207.floflow.api.domain.IngestBatch;
import io.github.yoonki1207.floflow.api.domain.IngestBatchRelease;
import io.github.yoonki1207.floflow.api.domain.IngestBatchReleaseStatus;
import io.github.yoonki1207.floflow.api.domain.IngestBatchStatus;
import io.github.yoonki1207.floflow.api.dto.IngestBatchResponse;
import io.github.yoonki1207.floflow.api.dto.IngestBatchSummaryResponse;
import io.github.yoonki1207.floflow.api.repository.DistributorRepository;
import io.github.yoonki1207.floflow.api.repository.IngestBatchReleaseRepository;
import io.github.yoonki1207.floflow.api.repository.IngestBatchReleaseRepository.StatusCount;
import io.github.yoonki1207.floflow.api.repository.IngestBatchRepository;
import io.github.yoonki1207.floflow.common.IngestQueues;
import io.github.yoonki1207.floflow.common.IngestReleaseRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class IngestBatchServiceTests {

    private static final UUID DISTRIBUTOR_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");

    /** Everything of the batch "batch-1" is below this, in the bucket "ingest". */
    private static final String FOLDER = DISTRIBUTOR_ID + "/batch-1/";

    /** How a bucket event names that batch's signal file: the bucket, then the key. */
    private static final String SIGNAL = "ingest/" + FOLDER + "BatchComplete.json";

    // Stand-ins that record calls instead of talking to real storage or a database. The
    // transaction manager stand-in lets the test see where a transaction begins and commits.
    private final IngestBucket bucket = mock(IngestBucket.class);
    private final DistributorRepository distributorRepository = mock(DistributorRepository.class);
    private final IngestBatchRepository batchRepository = mock(IngestBatchRepository.class);
    private final IngestBatchReleaseRepository releaseRepository = mock(IngestBatchReleaseRepository.class);
    private final OutboxService outbox = mock(OutboxService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final IngestBatchService service = new IngestBatchService(
            bucket, distributorRepository, batchRepository, releaseRepository, outbox,
            JsonMapper.builder().build(), new TransactionTemplate(transactionManager));

    @BeforeEach
    void theDistributorExistsAndNoBatchIsKnown() {
        when(bucket.name()).thenReturn("ingest");
        when(distributorRepository.existsById(DISTRIBUTOR_ID)).thenReturn(true);
        when(batchRepository.findByDistributorIdAndBatchId(any(), any())).thenReturn(Optional.empty());
        when(releaseRepository.save(any(IngestBatchRelease.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void registersANewBatchAndQueuesARequestForEachRelease() {
        signalFileSays("{\"releases\": [\"album-a\", \"album-b\"]}");

        service.onSignal(SIGNAL);

        IngestBatch batch = savedBatch();
        assertThat(batch.getDistributorId()).isEqualTo(DISTRIBUTOR_ID);
        assertThat(batch.getBatchId()).isEqualTo("batch-1");
        assertThat(batch.getStatus()).isEqualTo(IngestBatchStatus.PROCESSING);
        List<IngestBatchRelease> releases = savedReleases();
        assertThat(releases).extracting(IngestBatchRelease::getFolder).containsExactly("album-a", "album-b");
        for (IngestBatchRelease release : releases) {
            assertThat(release.getIngestBatchId()).isEqualTo(batch.getId());
            assertThat(release.getStatus()).isEqualTo(IngestBatchReleaseStatus.PENDING);
            verify(outbox).enqueue(IngestQueues.RELEASE_REQUESTS, new IngestReleaseRequest(release.getId()));
        }
        // No result yet: the releases have only been asked for.
        verify(bucket, never()).writeJson(any(), any());
    }

    @Test
    void savesTheBatchItsReleasesAndTheirRequestsInOneTransaction() {
        signalFileSays("{\"releases\": [\"album-a\"]}");

        service.onSignal(SIGNAL);

        InOrder order = inOrder(transactionManager, batchRepository, releaseRepository, outbox);
        order.verify(transactionManager).getTransaction(any());
        order.verify(batchRepository).save(any(IngestBatch.class));
        order.verify(releaseRepository).save(any(IngestBatchRelease.class));
        order.verify(outbox).enqueue(any(), any());
        order.verify(transactionManager).commit(any());
    }

    @Test
    void ignoresAFileThatIsNotTheSignalFileOfAKnownDistributorsBatch() {
        UUID stranger = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");

        service.onSignal("other-bucket/" + FOLDER + "BatchComplete.json");
        // One folder too few, and one too many.
        service.onSignal("ingest/" + DISTRIBUTOR_ID + "/BatchComplete.json");
        service.onSignal("ingest/" + FOLDER + "album-a/BatchComplete.json");
        service.onSignal("ingest/not-an-id/batch-1/BatchComplete.json");
        service.onSignal("ingest/" + stranger + "/batch-1/BatchComplete.json");
        // Longer than the column that holds a batch id.
        service.onSignal("ingest/" + DISTRIBUTOR_ID + "/" + "b".repeat(101) + "/BatchComplete.json");

        verify(bucket, never()).readJson(any());
        verifyNoInteractions(batchRepository, releaseRepository, outbox, transactionManager);
    }

    @Test
    void refusesASignalFileThatDoesNotListFoldersOfTheBatch() {
        assertThat(refusalOf("{\"releases\": []}")).isEqualTo("releases must have at least one item.");
        assertThat(refusalOf("{}")).isEqualTo("releases must have at least one item.");
        assertThat(refusalOf("{\"releases\": [\"album-a\", \" \"]}")).isEqualTo("releases[1] is required.");
        assertThat(refusalOf("{\"releases\": [\"album-a/resources\"]}")).isEqualTo(
                "releases[0] must be the name of a folder in the batch's folder, without a slash.");
        assertThat(refusalOf("{\"releases\": [\"" + "a".repeat(256) + "\"]}"))
                .isEqualTo("releases[0] must be at most 255 characters.");
        assertThat(refusalOf("{\"releases\": [\"album-a\", \"album-b\", \"album-a\"]}"))
                .isEqualTo("releases[2] names album-a, which is already in the list.");
        assertThat(refusalOf("{\"releases\": ")).startsWith("BatchComplete.json could not be read: ");
        // Valid JSON, but the mapper reads it as no object at all instead of failing.
        assertThat(refusalOf("null")).isEqualTo("BatchComplete.json must be a JSON object, not null.");

        // A refused batch has no releases, so nothing was asked for.
        verifyNoInteractions(releaseRepository, outbox, transactionManager);
    }

    @Test
    void refusesABatchWhoseSignalFileCannotBeFetched() {
        when(bucket.readJson(FOLDER + "BatchComplete.json")).thenThrow(
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "BatchComplete.json is larger than 1 MB."));

        service.onSignal(SIGNAL);

        assertThat(savedBatch().getStatus()).isEqualTo(IngestBatchStatus.REJECTED);
        assertThat(savedBatch().getReason()).isEqualTo("BatchComplete.json is larger than 1 MB.");
    }

    @Test
    void writesWhyABatchWasRefusedIntoItsResultFileBeforeSayingSo() {
        signalFileSays("{\"releases\": []}");

        service.onSignal(SIGNAL);

        InOrder order = inOrder(bucket, batchRepository);
        ArgumentCaptor<byte[]> written = ArgumentCaptor.forClass(byte[].class);
        order.verify(bucket).writeJson(eq(FOLDER + "Ack.json"), written.capture());
        order.verify(batchRepository).save(any(IngestBatch.class));
        String ack = new String(written.getValue(), StandardCharsets.UTF_8);
        assertThat(JsonPath.<String>read(ack, "$.batchId")).isEqualTo("batch-1");
        assertThat(JsonPath.<String>read(ack, "$.status")).isEqualTo("REJECTED");
        assertThat(JsonPath.<String>read(ack, "$.reason")).isEqualTo("releases must have at least one item.");
        assertThat(JsonPath.<List<Object>>read(ack, "$.releases")).isEmpty();
    }

    @Test
    void readsTheSignalFileAgainForABatchThatWasRefused() {
        IngestBatch refused = batch();
        refused.reject("releases must have at least one item.", Instant.now());
        when(batchRepository.findByDistributorIdAndBatchId(DISTRIBUTOR_ID, "batch-1")).thenReturn(Optional.of(refused));
        signalFileSays("{\"releases\": [\"album-a\"]}");

        service.onSignal(SIGNAL);

        // The same row goes on, not a second batch.
        assertThat(savedBatch()).isSameAs(refused);
        assertThat(refused.getStatus()).isEqualTo(IngestBatchStatus.PROCESSING);
        assertThat(refused.getReason()).isNull();
        assertThat(savedReleases()).extracting(IngestBatchRelease::getFolder).containsExactly("album-a");
    }

    @Test
    void triesAgainEveryReleaseOfAKnownBatchThatWasNotTakenIn() {
        IngestBatch done = batch();
        done.finish(Instant.now());
        IngestBatchRelease waiting = new IngestBatchRelease(UUID.randomUUID(), done.getId(), "album-b");
        when(batchRepository.findByDistributorIdAndBatchId(DISTRIBUTOR_ID, "batch-1")).thenReturn(Optional.of(done));
        when(releaseRepository.findByIngestBatchIdAndStatus(done.getId(), IngestBatchReleaseStatus.PENDING))
                .thenReturn(List.of(waiting));
        when(releaseRepository.existsByIngestBatchIdAndStatus(done.getId(), IngestBatchReleaseStatus.PENDING))
                .thenReturn(true);

        service.onSignal(SIGNAL);

        // The refused and failed ones wait again first, so the requests go to all that wait now.
        InOrder order = inOrder(transactionManager, releaseRepository, batchRepository, outbox);
        order.verify(transactionManager).getTransaction(any());
        order.verify(releaseRepository).makeUnacceptedPendingAgain(done.getId());
        order.verify(batchRepository).save(done);
        order.verify(outbox).enqueue(IngestQueues.RELEASE_REQUESTS, new IngestReleaseRequest(waiting.getId()));
        order.verify(transactionManager).commit(any());
        assertThat(done.getStatus()).isEqualTo(IngestBatchStatus.PROCESSING);
        // The list of releases is the one from the first time; the file is not read again.
        verify(bucket, never()).readJson(any());
        verify(bucket, never()).writeJson(any(), any());
    }

    @Test
    void finishesAKnownBatchAtOnceWhenNothingIsLeftToTry() {
        IngestBatch done = batch();
        done.finish(Instant.now());
        when(batchRepository.findByDistributorIdAndBatchId(DISTRIBUTOR_ID, "batch-1")).thenReturn(Optional.of(done));
        when(batchRepository.findById(done.getId())).thenReturn(Optional.of(done));
        when(releaseRepository.findByIngestBatchIdAndStatus(done.getId(), IngestBatchReleaseStatus.PENDING))
                .thenReturn(List.of());

        service.onSignal(SIGNAL);

        // No request was sent, so no release will come by to finish the batch.
        verify(outbox, never()).enqueue(any(), any());
        verify(bucket).writeJson(eq(FOLDER + "Ack.json"), any());
        assertThat(done.getStatus()).isEqualTo(IngestBatchStatus.DONE);
    }

    @Test
    void doesNotFinishABatchWhileAReleaseWaits() {
        UUID batchId = UUID.randomUUID();
        when(releaseRepository.existsByIngestBatchIdAndStatus(batchId, IngestBatchReleaseStatus.PENDING))
                .thenReturn(true);

        service.finishIfDone(batchId);

        verify(bucket, never()).writeJson(any(), any());
        verifyNoInteractions(batchRepository);
    }

    @Test
    void writesTheResultFileAndThenMarksTheBatchDone() {
        IngestBatch batch = batch();
        UUID releaseId = UUID.randomUUID();
        IngestBatchRelease accepted = new IngestBatchRelease(UUID.randomUUID(), batch.getId(), "album-a");
        accepted.accept(releaseId, Instant.now());
        IngestBatchRelease rejected = new IngestBatchRelease(UUID.randomUUID(), batch.getId(), "album-b");
        rejected.reject("release.json was not found.", Instant.now());
        when(batchRepository.findById(batch.getId())).thenReturn(Optional.of(batch));
        when(releaseRepository.findByIngestBatchIdOrderByFolderAsc(batch.getId()))
                .thenReturn(List.of(accepted, rejected));

        service.finishIfDone(batch.getId());

        // The file first: if writing it fails, the batch must not say DONE.
        InOrder order = inOrder(bucket, batchRepository);
        ArgumentCaptor<byte[]> written = ArgumentCaptor.forClass(byte[].class);
        order.verify(bucket).writeJson(eq(FOLDER + "Ack.json"), written.capture());
        order.verify(batchRepository).save(batch);
        assertThat(batch.getStatus()).isEqualTo(IngestBatchStatus.DONE);
        assertThat(batch.getFinishedAt()).isNotNull();

        String ack = new String(written.getValue(), StandardCharsets.UTF_8);
        assertThat(JsonPath.<String>read(ack, "$.status")).isEqualTo("DONE");
        assertThat(JsonPath.<String>read(ack, "$.finishedAt")).isNotNull();
        assertThat(JsonPath.<List<String>>read(ack, "$.releases[*].folder")).containsExactly("album-a", "album-b");
        assertThat(JsonPath.<String>read(ack, "$.releases[0].status")).isEqualTo("ACCEPTED");
        assertThat(JsonPath.<String>read(ack, "$.releases[0].releaseId")).isEqualTo(releaseId.toString());
        assertThat(JsonPath.<String>read(ack, "$.releases[1].status")).isEqualTo("REJECTED");
        assertThat(JsonPath.<String>read(ack, "$.releases[1].reason")).isEqualTo("release.json was not found.");
    }

    @Test
    void doesNotTryABatchAgainWhileItsResultFileIsBeingWritten() throws Exception {
        IngestBatch batch = batch();
        when(batchRepository.findByDistributorIdAndBatchId(DISTRIBUTOR_ID, "batch-1")).thenReturn(Optional.of(batch));
        when(batchRepository.findById(batch.getId())).thenReturn(Optional.of(batch));
        // Writing the result file takes until the test lets it end.
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch mayEnd = new CountDownLatch(1);
        doAnswer(call -> {
            writing.countDown();
            mayEnd.await();
            return null;
        }).when(bucket).writeJson(any(), any());
        Thread finishing = new Thread(() -> service.finishIfDone(batch.getId()));
        finishing.start();
        writing.await();

        // The signal file is uploaded again in the middle of that, and has to wait its turn.
        Thread signal = new Thread(() -> service.onSignal(SIGNAL));
        signal.start();

        try {
            await().until(() -> signal.getState() == Thread.State.BLOCKED);
            verify(releaseRepository, never()).makeUnacceptedPendingAgain(any());
        } finally {
            mayEnd.countDown();
        }
        finishing.join();
        signal.join();
        verify(releaseRepository).makeUnacceptedPendingAgain(batch.getId());
    }

    @Test
    void listsBatchesWithHowManyOfTheirReleasesHaveEachStatus() {
        IngestBatch batch = batch();
        IngestBatch empty = new IngestBatch(UUID.randomUUID(), DISTRIBUTOR_ID, "batch-0", Instant.now());
        when(batchRepository.findAllByOrderByDetectedAtDesc()).thenReturn(List.of(batch, empty));
        when(distributorRepository.findAllById(List.of(DISTRIBUTOR_ID, DISTRIBUTOR_ID)))
                .thenReturn(List.of(distributor()));
        List<StatusCount> counts = List.of(
                count(batch.getId(), IngestBatchReleaseStatus.ACCEPTED, 3),
                count(batch.getId(), IngestBatchReleaseStatus.REJECTED, 1));
        when(releaseRepository.countByBatchAndStatus()).thenReturn(counts);

        List<IngestBatchSummaryResponse> listed = service.list();

        assertThat(listed).extracting(IngestBatchSummaryResponse::batchId).containsExactly("batch-1", "batch-0");
        IngestBatchSummaryResponse first = listed.get(0);
        assertThat(first.id()).isEqualTo(batch.getId());
        assertThat(first.distributorName()).isEqualTo("Distributor A");
        assertThat(first.status()).isEqualTo(IngestBatchStatus.PROCESSING);
        assertThat(List.of(first.pending(), first.accepted(), first.rejected(), first.failed()))
                .containsExactly(0L, 3L, 1L, 0L);
        // A batch none of whose releases was counted has zero of each.
        IngestBatchSummaryResponse second = listed.get(1);
        assertThat(List.of(second.pending(), second.accepted(), second.rejected(), second.failed()))
                .containsExactly(0L, 0L, 0L, 0L);
    }

    @Test
    void showsOneBatchWithWhatBecameOfEachRelease() {
        IngestBatch batch = batch();
        IngestBatchRelease failed = new IngestBatchRelease(UUID.randomUUID(), batch.getId(), "album-a");
        when(batchRepository.findById(batch.getId())).thenReturn(Optional.of(batch));
        when(distributorRepository.findById(DISTRIBUTOR_ID)).thenReturn(Optional.of(distributor()));
        when(releaseRepository.findByIngestBatchIdOrderByFolderAsc(batch.getId())).thenReturn(List.of(failed));

        IngestBatchResponse shown = service.get(batch.getId());

        assertThat(shown.batchId()).isEqualTo("batch-1");
        assertThat(shown.distributorName()).isEqualTo("Distributor A");
        assertThat(shown.releases()).singleElement().satisfies(release -> {
            assertThat(release.folder()).isEqualTo("album-a");
            assertThat(release.status()).isEqualTo(IngestBatchReleaseStatus.PENDING);
            assertThat(release.releaseId()).isNull();
        });
    }

    @Test
    void anUnknownBatchIsNotFound() {
        UUID id = UUID.randomUUID();
        when(batchRepository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(id))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getReason()).isEqualTo("No ingest batch has the id " + id + ".");
                });
    }

    private void signalFileSays(String json) {
        when(bucket.readJson(FOLDER + "BatchComplete.json")).thenReturn(json.getBytes(StandardCharsets.UTF_8));
    }

    /** Reports a signal file with this content and returns why its batch was refused. */
    private String refusalOf(String json) {
        signalFileSays(json);
        service.onSignal(SIGNAL);
        IngestBatch batch = savedBatch();
        assertThat(batch.getStatus()).isEqualTo(IngestBatchStatus.REJECTED);
        return batch.getReason();
    }

    /** The batch that was saved last. */
    private IngestBatch savedBatch() {
        ArgumentCaptor<IngestBatch> saved = ArgumentCaptor.forClass(IngestBatch.class);
        verify(batchRepository, atLeastOnce()).save(saved.capture());
        return saved.getValue();
    }

    private List<IngestBatchRelease> savedReleases() {
        ArgumentCaptor<IngestBatchRelease> saved = ArgumentCaptor.forClass(IngestBatchRelease.class);
        verify(releaseRepository, atLeastOnce()).save(saved.capture());
        return saved.getAllValues();
    }

    /** The batch "batch-1", as it is right after it was registered. */
    private static IngestBatch batch() {
        return new IngestBatch(UUID.randomUUID(), DISTRIBUTOR_ID, "batch-1", Instant.now());
    }

    private static Distributor distributor() {
        return new Distributor(DISTRIBUTOR_ID, "Distributor A", Instant.parse("2026-01-01T00:00:00Z"), null,
                Instant.parse("2026-01-01T00:00:00Z"));
    }

    private static StatusCount count(UUID batchId, IngestBatchReleaseStatus status, long folders) {
        StatusCount count = mock(StatusCount.class);
        when(count.getIngestBatchId()).thenReturn(batchId);
        when(count.getStatus()).thenReturn(status);
        when(count.getFolders()).thenReturn(folders);
        return count;
    }

}
