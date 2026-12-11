package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.domain.Distributor;
import io.github.yoonki1207.floflow.api.domain.IngestBatch;
import io.github.yoonki1207.floflow.api.domain.IngestBatchRelease;
import io.github.yoonki1207.floflow.api.domain.IngestBatchReleaseStatus;
import io.github.yoonki1207.floflow.api.domain.IngestBatchStatus;
import io.github.yoonki1207.floflow.api.dto.BatchAck;
import io.github.yoonki1207.floflow.api.dto.BatchComplete;
import io.github.yoonki1207.floflow.api.dto.IngestBatchResponse;
import io.github.yoonki1207.floflow.api.dto.IngestBatchSummaryResponse;
import io.github.yoonki1207.floflow.api.repository.DistributorRepository;
import io.github.yoonki1207.floflow.api.repository.IngestBatchReleaseRepository;
import io.github.yoonki1207.floflow.api.repository.IngestBatchReleaseRepository.StatusCount;
import io.github.yoonki1207.floflow.api.repository.IngestBatchRepository;
import io.github.yoonki1207.floflow.common.IngestQueues;
import io.github.yoonki1207.floflow.common.IngestReleaseRequest;
import java.time.Instant;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The batches distributors upload to the ingest bucket: registers a batch when its signal file
 * appears, writes its result file once none of its releases waits any more, and shows batches.
 * {@link IngestReleaseService} takes in the releases one by one.
 */
@Service
public class IngestBatchService {

    private static final Logger log = LoggerFactory.getLogger(IngestBatchService.class);

    /** The file a distributor uploads last, into the batch's folder, to say the batch is complete. */
    public static final String SIGNAL_FILE = "BatchComplete.json";

    /** The file the api writes into the batch's folder to say what became of each release. */
    public static final String ACK_FILE = "Ack.json";

    /** The size of ingest_batches.batch_id in V9__create_ingest_batches.sql. */
    private static final int MAX_BATCH_ID_LENGTH = 100;

    /** The size of ingest_batch_releases.folder in the same file. */
    private static final int MAX_FOLDER_LENGTH = 255;

    private final IngestBucket bucket;
    private final DistributorRepository distributorRepository;
    private final IngestBatchRepository batchRepository;
    private final IngestBatchReleaseRepository releaseRepository;
    private final OutboxService outbox;
    private final JsonMapper jsonMapper;
    private final TransactionTemplate transaction;

    public IngestBatchService(IngestBucket bucket, DistributorRepository distributorRepository,
            IngestBatchRepository batchRepository, IngestBatchReleaseRepository releaseRepository,
            OutboxService outbox, JsonMapper jsonMapper, TransactionTemplate transaction) {
        this.bucket = bucket;
        this.distributorRepository = distributorRepository;
        this.batchRepository = batchRepository;
        this.releaseRepository = releaseRepository;
        this.outbox = outbox;
        this.jsonMapper = jsonMapper;
        this.transaction = transaction;
    }

    /**
     * Acts on a signal file that was uploaded. The first time, the batch is registered and each
     * of its releases gets a request to be taken in. Any later time means "look at this batch
     * again": every release that was not taken in is tried again. So a distributor who adds a
     * missing file uploads the signal file once more, and so does an operator after an outage.
     * Releases that were taken in are never touched again, so the same event twice does no harm.
     *
     * @param path the bucket's name, a slash, and the signal file's key, as the bucket event has it
     */
    public synchronized void onSignal(String path) {
        String[] parts = path.split("/");
        // {bucket}/{distributor id}/{batch id}/BatchComplete.json, and nothing else.
        Optional<UUID> distributorId = parts.length == 4 && parts[0].equals(bucket.name())
                && parts[3].equals(SIGNAL_FILE) && !parts[2].isBlank() && parts[2].length() <= MAX_BATCH_ID_LENGTH
                ? knownDistributor(parts[1])
                : Optional.empty();
        if (distributorId.isEmpty()) {
            // Nothing can be recorded for it: there is no distributor or no batch id to file it under.
            log.warn("Ignoring the uploaded file {}: it is not the signal file of a known distributor's batch", path);
            return;
        }
        String batchId = parts[2];

        Optional<IngestBatch> known = batchRepository.findByDistributorIdAndBatchId(distributorId.get(), batchId);
        if (known.isPresent() && known.get().getStatus() != IngestBatchStatus.REJECTED) {
            processAgain(known.get());
            return;
        }
        // A batch whose signal file was refused has no releases yet, so it is read like a new one.
        register(known.orElseGet(() -> new IngestBatch(UUID.randomUUID(), distributorId.get(), batchId, Instant.now())));
    }

    /**
     * Writes the batch's result file and marks the batch DONE, unless one of its releases still
     * waits. Called whenever a release stops waiting, so the call after the last one finishes the
     * batch. Calling it again writes the same file again.
     *
     * <p>Three listener threads call this method and {@link #onSignal}, and only one of them runs
     * either at a time. Otherwise a signal file uploaded again while the result file is being
     * written could have its releases tried again and their result written first, and the older
     * result would then replace the newer one. A lock in this process is enough because there is
     * one api instance.
     */
    public synchronized void finishIfDone(UUID batchId) {
        if (releaseRepository.existsByIngestBatchIdAndStatus(batchId, IngestBatchReleaseStatus.PENDING)) {
            return;
        }
        IngestBatch batch = batchRepository.findById(batchId).orElseThrow();
        batch.finish(Instant.now());
        // The file first, so a batch that says DONE always has one. If the storage is down the
        // batch stays PROCESSING, and uploading the signal file again tries once more.
        writeAck(batch, releaseRepository.findByIngestBatchIdOrderByFolderAsc(batchId));
        batchRepository.save(batch);
        log.info("Batch {} of distributor {} is DONE", batch.getBatchId(), batch.getDistributorId());
    }

    /** All batches, the one reported last first, each with how many of its releases have each status. */
    public List<IngestBatchSummaryResponse> list() {
        List<IngestBatch> batches = batchRepository.findAllByOrderByDetectedAtDesc();
        // One query for the names and one for the counts, instead of two per batch.
        Map<UUID, String> distributorNames = distributorRepository
                .findAllById(batches.stream().map(IngestBatch::getDistributorId).toList()).stream()
                .collect(Collectors.toMap(Distributor::getId, Distributor::getName));
        Map<UUID, Map<IngestBatchReleaseStatus, Long>> counts = new HashMap<>();
        for (StatusCount count : releaseRepository.countByBatchAndStatus()) {
            counts.computeIfAbsent(count.getIngestBatchId(), id -> new EnumMap<>(IngestBatchReleaseStatus.class))
                    .put(count.getStatus(), count.getFolders());
        }

        return batches.stream()
                .map(batch -> {
                    Function<IngestBatchReleaseStatus, Long> count = status ->
                            counts.getOrDefault(batch.getId(), Map.of()).getOrDefault(status, 0L);
                    return new IngestBatchSummaryResponse(
                            batch.getId(), batch.getDistributorId(), distributorNames.get(batch.getDistributorId()),
                            batch.getBatchId(), batch.getStatus(), batch.getReason(), batch.getDetectedAt(),
                            batch.getFinishedAt(),
                            count.apply(IngestBatchReleaseStatus.PENDING),
                            count.apply(IngestBatchReleaseStatus.ACCEPTED),
                            count.apply(IngestBatchReleaseStatus.REJECTED),
                            count.apply(IngestBatchReleaseStatus.FAILED));
                })
                .toList();
    }

    /**
     * One batch with what became of each of its release folders.
     *
     * @throws ResponseStatusException with 404 if no batch has the id
     */
    public IngestBatchResponse get(UUID id) {
        IngestBatch batch = batchRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No ingest batch has the id " + id + "."));
        Distributor distributor = distributorRepository.findById(batch.getDistributorId()).orElseThrow();
        return new IngestBatchResponse(
                batch.getId(), batch.getDistributorId(), distributor.getName(), batch.getBatchId(),
                batch.getStatus(), batch.getReason(), batch.getDetectedAt(), batch.getFinishedAt(),
                releaseRepository.findByIngestBatchIdOrderByFolderAsc(id).stream()
                        .map(BatchAck.ReleaseResult::from)
                        .toList());
    }

    /** The key prefix of everything in a batch: {@code {distributor id}/{batch id}/}. */
    static String folderOf(IngestBatch batch) {
        return batch.getDistributorId() + "/" + batch.getBatchId() + "/";
    }

    /** The distributor with this id, if the text is an id and a distributor has it. */
    private Optional<UUID> knownDistributor(String text) {
        try {
            UUID id = UUID.fromString(text);
            return distributorRepository.existsById(id) ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Reads a batch's signal file and, if it can be used, queues one request per release folder. */
    private void register(IngestBatch batch) {
        List<String> folders;
        try {
            folders = foldersIn(readSignal(batch));
        } catch (ResponseStatusException e) {
            batch.reject(e.getReason(), Instant.now());
            // The file first, as in finishIfDone: a batch that says REJECTED always has one.
            writeAck(batch, List.of());
            batchRepository.save(batch);
            log.warn("Batch {} of distributor {} is REJECTED: {}",
                    batch.getBatchId(), batch.getDistributorId(), e.getReason());
            return;
        }

        batch.process();
        // The batch, its releases, and their requests are saved together or not at all. With
        // only the rows saved, the releases would wait for requests nobody sends.
        transaction.executeWithoutResult(status -> {
            batchRepository.save(batch);
            for (String folder : folders) {
                IngestBatchRelease release = releaseRepository.save(
                        new IngestBatchRelease(UUID.randomUUID(), batch.getId(), folder));
                outbox.enqueue(IngestQueues.RELEASE_REQUESTS, new IngestReleaseRequest(release.getId()));
            }
        });
        log.info("Batch {} of distributor {} is registered with {} releases",
                batch.getBatchId(), batch.getDistributorId(), folders.size());
    }

    /** Tries every release of a known batch again that was not taken in. */
    private void processAgain(IngestBatch batch) {
        batch.process();
        transaction.executeWithoutResult(status -> {
            releaseRepository.makeUnacceptedPendingAgain(batch.getId());
            batchRepository.save(batch);
            // Also the ones that were PENDING already: their requests may have been lost.
            for (IngestBatchRelease release : releaseRepository.findByIngestBatchIdAndStatus(
                    batch.getId(), IngestBatchReleaseStatus.PENDING)) {
                outbox.enqueue(IngestQueues.RELEASE_REQUESTS, new IngestReleaseRequest(release.getId()));
            }
        });
        // If nothing waits after all, this is what finishes the batch: no request will.
        finishIfDone(batch.getId());
    }

    private BatchComplete readSignal(IngestBatch batch) {
        byte[] json = bucket.readJson(folderOf(batch) + SIGNAL_FILE);
        BatchComplete signal;
        try {
            signal = jsonMapper.readValue(json, BatchComplete.class);
        } catch (JacksonException e) {
            throw refused(SIGNAL_FILE + " could not be read: " + e.getOriginalMessage());
        }
        // A file that holds only the JSON value null is read without an error, as no object.
        if (signal == null) {
            throw refused(SIGNAL_FILE + " must be a JSON object, not null.");
        }
        return signal;
    }

    /**
     * The release folders a signal file lists, after checking that each can be stored as a row
     * and names one folder.
     */
    private static List<String> foldersIn(BatchComplete signal) {
        if (signal.releases() == null || signal.releases().isEmpty()) {
            throw refused("releases must have at least one item.");
        }
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < signal.releases().size(); i++) {
            String at = "releases[" + i + "]";
            String folder = signal.releases().get(i);
            if (folder == null || folder.isBlank()) {
                throw refused(at + " is required.");
            }
            if (folder.contains("/")) {
                throw refused(at + " must be the name of a folder in the batch's folder, without a slash.");
            }
            if (folder.length() > MAX_FOLDER_LENGTH) {
                throw refused(at + " must be at most " + MAX_FOLDER_LENGTH + " characters.");
            }
            if (!seen.add(folder)) {
                throw refused(at + " names " + folder + ", which is already in the list.");
            }
        }
        return signal.releases();
    }

    private void writeAck(IngestBatch batch, List<IngestBatchRelease> releases) {
        bucket.writeJson(folderOf(batch) + ACK_FILE, jsonMapper.writeValueAsBytes(BatchAck.from(batch, releases)));
    }

    /** A refusal of the delivery, reported the way the checks shared with HTTP deliveries report theirs. */
    private static ResponseStatusException refused(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

}
