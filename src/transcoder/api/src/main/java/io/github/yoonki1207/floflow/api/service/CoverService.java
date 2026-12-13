package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.ReleaseCover;
import io.github.yoonki1207.floflow.api.domain.ReleaseCover.Status;
import io.github.yoonki1207.floflow.api.repository.ReleaseCoverRepository;
import io.github.yoonki1207.floflow.common.CoverQueues;
import io.github.yoonki1207.floflow.common.CoverRequest;
import io.github.yoonki1207.floflow.common.CoverResult;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.s3.S3Client;

@Service
public class CoverService {

    private static final Logger log = LoggerFactory.getLogger(CoverService.class);
    static final String ORIGINAL_PREFIX = "covers/originals/";

    private final S3Client s3;
    private final String bucket;
    private final ReleaseCoverRepository repository;
    private final OutboxService outbox;
    private final Duration deadline;

    public CoverService(S3Client s3, S3Properties properties, ReleaseCoverRepository repository, OutboxService outbox,
            @Value("${cover.pending.deadline:30m}") Duration deadline) {
        this.s3 = s3;
        this.bucket = properties.bucket();
        this.repository = repository;
        this.outbox = outbox;
        this.deadline = deadline;
    }

    public record StoredCover(UUID id, String filename, String key) {
    }

    /** Only the worker parses the image. The API checks the delivery envelope before storing anything. */
    public StoredCover store(DeliveredFile file) {
        if (file.size() <= 0 || file.size() > CoverRequest.MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The cover is empty or larger than 10 MiB.");
        }
        String name = file.name().toLowerCase(Locale.ROOT);
        String extension;
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
            extension = ".jpg";
        } else if (name.endsWith(".png")) {
            extension = ".png";
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The cover must be a .jpg, .jpeg or .png file.");
        }

        UUID id = UUID.randomUUID();
        String key = ORIGINAL_PREFIX + id + extension;
        file.store(s3, bucket, key);
        return new StoredCover(id, file.name(), key);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ReleaseCover record(UUID releaseId, StoredCover stored) {
        ReleaseCover cover = new ReleaseCover(stored.id(), releaseId, stored.filename(), stored.key(), Instant.now());
        repository.save(cover);
        outbox.enqueue(CoverQueues.REQUESTS, new CoverRequest(stored.id(), stored.key()));
        return cover;
    }

    public ReleaseCover find(UUID releaseId) {
        return repository.findByReleaseId(releaseId).orElse(null);
    }

    public void applyResult(CoverResult result) {
        UUID id = result.coverId();
        boolean ready = result.status() == CoverResult.Status.SUCCEEDED;
        repository.finishIfPending(id, Status.valueOf(result.status().name()),
                result.originalWidth(), result.originalHeight(),
                ready ? CoverRequest.processedKey(id, CoverRequest.THUMBNAIL_SIZE) : null,
                ready ? CoverRequest.processedKey(id, CoverRequest.MEDIUM_SIZE) : null,
                result.failureReason(), Instant.now());
    }

    public void markFailed(UUID id) {
        if (repository.finishIfPending(id, Status.FAILED, null, null, null, null,
                "The server could not finish processing the cover.", Instant.now()) == 1) {
            log.warn("Cover {} is FAILED after the worker exhausted its retries", id);
        }
    }

    /** A database outage may outlast all attempts to record a result or a dead letter. */
    @Scheduled(fixedDelayString = "${cover.pending.check-delay-ms:60000}")
    public void failOverdueCovers() {
        Instant now = Instant.now();
        int failed = repository.failPendingCreatedBefore(now.minus(deadline), now);
        if (failed > 0) {
            log.warn("Marked {} overdue cover(s) FAILED after {}", failed, deadline);
        }
    }

    /** Only the two small, re-encoded images can be fetched. The original remains private. */
    public byte[] image(UUID releaseId, int size) {
        if (size != CoverRequest.THUMBNAIL_SIZE && size != CoverRequest.MEDIUM_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "size must be 150 or 500.");
        }
        ReleaseCover cover = repository.findByReleaseId(releaseId)
                .filter(c -> c.getStatus() == Status.SUCCEEDED)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No cover is available."));
        String key = size == CoverRequest.THUMBNAIL_SIZE ? cover.getThumbnailKey() : cover.getMediumKey();
        return s3.getObjectAsBytes(request -> request.bucket(bucket).key(key)).asByteArray();
    }

}
