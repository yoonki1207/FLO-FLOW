package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.config.IngestProperties;
import io.github.yoonki1207.floflow.api.domain.IngestBatch;
import io.github.yoonki1207.floflow.api.domain.IngestBatchRelease;
import io.github.yoonki1207.floflow.api.domain.IngestBatchReleaseStatus;
import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery;
import io.github.yoonki1207.floflow.api.repository.IngestBatchReleaseRepository;
import io.github.yoonki1207.floflow.api.repository.IngestBatchRepository;
import io.github.yoonki1207.floflow.api.service.ReleaseService.Stored;
import io.github.yoonki1207.floflow.api.service.UploadService.StoredOriginal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes in one release folder of an uploaded batch: reads its description, checks it like a
 * delivery sent over HTTP, copies its audio files to where originals are kept, and stores its
 * rows.
 */
@Service
public class IngestReleaseService {

    private static final Logger log = LoggerFactory.getLogger(IngestReleaseService.class);

    /** The release's description, in the release's folder. The same JSON an HTTP delivery sends. */
    static final String DESCRIPTION_FILE = "release.json";

    /** The folder below the release's folder that holds its audio files. */
    static final String AUDIO_FOLDER = "resources/";

    /** Shown to the distributor. The real cause is in this app's log. */
    static final String FAILED_REASON =
            "The service could not take this release in. Upload the signal file again to have it tried again.";

    private final IngestBucket bucket;
    private final DataSize maxFileSize;
    private final IngestBatchRepository batchRepository;
    private final IngestBatchReleaseRepository releaseRepository;
    private final ReleaseService releaseService;
    private final IngestBatchService batchService;
    private final JsonMapper jsonMapper;
    private final TransactionTemplate transaction;

    public IngestReleaseService(IngestBucket bucket, IngestProperties properties,
            IngestBatchRepository batchRepository, IngestBatchReleaseRepository releaseRepository,
            ReleaseService releaseService, IngestBatchService batchService, JsonMapper jsonMapper,
            TransactionTemplate transaction) {
        this.bucket = bucket;
        this.maxFileSize = properties.maxFileSize();
        this.batchRepository = batchRepository;
        this.releaseRepository = releaseRepository;
        this.releaseService = releaseService;
        this.batchService = batchService;
        this.jsonMapper = jsonMapper;
        this.transaction = transaction;
    }

    /**
     * Takes in a release folder if it still waits, and then finishes its batch if this was the
     * last one waiting. A request can arrive twice; the second time the folder no longer waits,
     * so only the batch is looked at. That part is not skipped, because the first time may have
     * stopped right after the folder was stored.
     *
     * <p>A problem with the delivery makes the folder REJECTED. Any other failure, such as the
     * storage or the database being down, leaves this method as an exception with the folder
     * still PENDING, so the request is tried again.
     */
    public void process(UUID batchReleaseId) {
        Optional<IngestBatchRelease> found = releaseRepository.findById(batchReleaseId);
        if (found.isEmpty()) {
            log.warn("Ignoring a request for unknown batch release {}", batchReleaseId);
            return;
        }
        IngestBatchRelease release = found.get();
        if (release.getStatus() == IngestBatchReleaseStatus.PENDING) {
            takeIn(release);
        }
        batchService.finishIfDone(release.getIngestBatchId());
    }

    /**
     * Records that the api gave up on a release folder after its retries. Only a PENDING folder
     * changes; one that another delivery of the same request took in or refused is left alone.
     */
    public void markFailed(UUID batchReleaseId) {
        if (releaseRepository.failIfPending(batchReleaseId, FAILED_REASON, Instant.now()) == 0) {
            log.info("Batch release {} is unknown or no longer PENDING, so the failed request is ignored",
                    batchReleaseId);
        } else {
            log.warn("Batch release {} is FAILED: the api gave up after its retries", batchReleaseId);
        }
        releaseRepository.findById(batchReleaseId)
                .ifPresent(release -> batchService.finishIfDone(release.getIngestBatchId()));
    }

    private void takeIn(IngestBatchRelease release) {
        IngestBatch batch = batchRepository.findById(release.getIngestBatchId()).orElseThrow();
        String folder = IngestBatchService.folderOf(batch) + release.getFolder() + "/";
        try {
            ReleaseDelivery delivery = readDescription(folder);
            List<DeliveredFile.InBucket> files = bucket.files(folder + AUDIO_FOLDER);
            for (DeliveredFile.InBucket file : files) {
                // An empty file has no first bytes to check, and no audio either.
                if (file.size() == 0 || file.size() > maxFileSize.toBytes()) {
                    throw refused("File " + file.name() + " is empty or larger than "
                            + maxFileSize.toMegabytes() + " MB.");
                }
            }
            // The same checks an HTTP delivery gets, then one copy per file inside the storage.
            List<StoredOriginal> originals = releaseService.checkAndStore(batch.getDistributorId(), delivery, files);

            // The release's rows and this folder's new status are saved together or not at all.
            // With only the rows saved, the request would come again, find the release already
            // delivered, and mark its own folder REJECTED.
            transaction.executeWithoutResult(status -> {
                Stored stored = releaseService.record(batch.getDistributorId(), delivery, originals);
                release.accept(stored.release().getId(), Instant.now());
                releaseRepository.save(release);
            });
            log.info("Release folder {} was taken in as release {}", folder, release.getReleaseId());
        } catch (ResponseStatusException e) {
            release.reject(e.getReason(), Instant.now());
            releaseRepository.save(release);
            log.info("Release folder {} is REJECTED: {}", folder, e.getReason());
        }
    }

    private ReleaseDelivery readDescription(String folder) {
        byte[] json = bucket.readJson(folder + DESCRIPTION_FILE);
        ReleaseDelivery delivery;
        try {
            delivery = jsonMapper.readValue(json, ReleaseDelivery.class);
        } catch (JacksonException e) {
            throw refused(DESCRIPTION_FILE + " could not be read: " + e.getOriginalMessage());
        }
        // A file that holds only the JSON value null is read without an error, as no object.
        if (delivery == null) {
            throw refused(DESCRIPTION_FILE + " must be a JSON object, not null.");
        }
        return delivery;
    }

    /** A refusal of the delivery, reported the way the checks shared with HTTP deliveries report theirs. */
    private static ResponseStatusException refused(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

}
