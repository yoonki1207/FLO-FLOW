package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.ReleaseCover;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.repository.ReleaseCoverRepository;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import io.github.yoonki1207.floflow.common.CoverRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * Deletes unreferenced originals and abandoned WebPs. A failed commit can leave unowned
 * originals, and a worker can stop after storing only one of a cover's two sizes.
 *
 * <p>A file is left alone until a grace period has passed since it was stored. A file stored a
 * moment ago may belong to an upload whose row is about to be committed.
 */
@Service
public class OrphanOriginalCleanup {

    private static final Logger log = LoggerFactory.getLogger(OrphanOriginalCleanup.class);

    /** Where UploadService stores originals: {@code originals/{id}.{extension}}. */
    private static final String PREFIX = "originals/";

    private final S3Client s3Client;
    private final String bucket;
    private final UploadRepository uploadRepository;
    private final ReleaseCoverRepository coverRepository;
    private final Duration gracePeriod;

    public OrphanOriginalCleanup(S3Client s3Client, S3Properties s3Properties, UploadRepository uploadRepository,
            ReleaseCoverRepository coverRepository, @Value("${upload.orphan.grace-period:7d}") Duration gracePeriod) {
        this.s3Client = s3Client;
        this.bucket = s3Properties.bucket();
        this.uploadRepository = uploadRepository;
        this.coverRepository = coverRepository;
        this.gracePeriod = gracePeriod;
    }

    /**
     * Runs once a day by default, because it lists every original and cover variant.
     *
     * @return how many files were deleted
     */
    @Scheduled(fixedDelayString = "${upload.orphan.cleanup-delay-ms:86400000}")
    public int deleteOrphans() {
        return deleteOrphansStoredBefore(Instant.now().minus(gracePeriod));
    }

    /**
     * Keeps all owned originals. A pending cover may still be writing the second image, so
     * protect its outputs just like a successful cover's.
     *
     * @return how many files were deleted
     */
    public int deleteOrphansStoredBefore(Instant cutoff) {
        int audio = deleteOrphans(PREFIX, cutoff, ids -> uploadRepository.findAllById(ids).stream()
                .map(Upload::getId).collect(Collectors.toSet()));
        int covers = deleteOrphans(CoverService.ORIGINAL_PREFIX, cutoff, ids -> coverRepository.findAllById(ids).stream()
                .map(ReleaseCover::getId).collect(Collectors.toSet()));
        int variants = deleteOrphans(CoverRequest.PROCESSED_PREFIX, cutoff, ids -> coverRepository.findAllById(ids)
                .stream().filter(cover -> cover.getStatus() == ReleaseCover.Status.PENDING
                        || cover.getStatus() == ReleaseCover.Status.SUCCEEDED)
                .map(ReleaseCover::getId).collect(Collectors.toSet()));
        return audio + covers + variants;
    }

    private int deleteOrphans(String prefix, Instant cutoff, Function<Set<UUID>, Set<UUID>> findKnownIds) {
        ListObjectsV2Request request = ListObjectsV2Request.builder().bucket(bucket).prefix(prefix).build();
        int deleted = 0;

        // S3 lists up to 1,000 files per page; the paginator fetches the next page as needed.
        for (ListObjectsV2Response page : s3Client.listObjectsV2Paginator(request)) {
            Map<UUID, List<S3Object>> candidates = new HashMap<>();
            for (S3Object object : page.contents()) {
                if (object.lastModified().isBefore(cutoff)) {
                    ownerIdOf(object.key(), prefix).ifPresent(id ->
                            candidates.computeIfAbsent(id, ignored -> new ArrayList<>()).add(object));
                }
            }

            // One query per page instead of one per file.
            Set<UUID> known = findKnownIds.apply(candidates.keySet());

            for (Map.Entry<UUID, List<S3Object>> candidate : candidates.entrySet()) {
                if (known.contains(candidate.getKey())) {
                    continue;
                }
                for (S3Object object : candidate.getValue()) {
                    s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(object.key()).build());
                    log.warn("Deleted orphaned file {} ({} bytes, stored {})",
                            object.key(), object.size(), object.lastModified());
                    deleted++;
                }
            }
        }
        return deleted;
    }

    /**
     * The upload or cover id in a key such as {@code originals/{id}.wav}, or empty for a key this app did
     * not write. Such a file is left alone: without an id, nothing says whose it is.
     */
    static Optional<UUID> ownerIdOf(String key, String prefix) {
        String name = key.substring(prefix.length());
        boolean variant = prefix.equals(CoverRequest.PROCESSED_PREFIX);
        int end = variant ? name.indexOf('/') : name.lastIndexOf('.');
        if (end < 0) {
            return Optional.empty();
        }
        try {
            UUID id = UUID.fromString(name.substring(0, end));
            if (variant && !key.equals(CoverRequest.processedKey(id, CoverRequest.THUMBNAIL_SIZE))
                    && !key.equals(CoverRequest.processedKey(id, CoverRequest.MEDIUM_SIZE))) {
                return Optional.empty();
            }
            return Optional.of(id);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

}
