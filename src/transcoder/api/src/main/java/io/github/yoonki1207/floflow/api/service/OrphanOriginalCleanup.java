package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
 * Deletes stored originals that no upload row refers to. An upload stores its file first and
 * commits its row second, so a failed commit leaves a file behind that nothing points to.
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
    private final Duration gracePeriod;

    public OrphanOriginalCleanup(S3Client s3Client, S3Properties s3Properties, UploadRepository uploadRepository,
            @Value("${upload.orphan.grace-period:7d}") Duration gracePeriod) {
        this.s3Client = s3Client;
        this.bucket = s3Properties.bucket();
        this.uploadRepository = uploadRepository;
        this.gracePeriod = gracePeriod;
    }

    /**
     * Deletes orphaned originals stored more than the grace period ago. Runs on a timer, once a
     * day by default, because it lists every stored original.
     *
     * @return how many files were deleted
     */
    @Scheduled(fixedDelayString = "${upload.orphan.cleanup-delay-ms:86400000}")
    public int deleteOrphans() {
        return deleteOrphansStoredBefore(Instant.now().minus(gracePeriod));
    }

    /**
     * Deletes the originals stored before the cutoff that no upload row refers to. Each deleted
     * file is logged, since nothing else records it.
     *
     * @return how many files were deleted
     */
    public int deleteOrphansStoredBefore(Instant cutoff) {
        ListObjectsV2Request request = ListObjectsV2Request.builder().bucket(bucket).prefix(PREFIX).build();
        int deleted = 0;

        // S3 lists up to 1,000 files per page; the paginator fetches the next page as needed.
        for (ListObjectsV2Response page : s3Client.listObjectsV2Paginator(request)) {
            Map<UUID, S3Object> candidates = new HashMap<>();
            for (S3Object object : page.contents()) {
                if (object.lastModified().isBefore(cutoff)) {
                    uploadIdOf(object.key()).ifPresent(id -> candidates.put(id, object));
                }
            }

            // One query per page instead of one per file.
            Set<UUID> known = uploadRepository.findAllById(candidates.keySet()).stream()
                    .map(Upload::getId)
                    .collect(Collectors.toSet());

            for (Map.Entry<UUID, S3Object> candidate : candidates.entrySet()) {
                if (known.contains(candidate.getKey())) {
                    continue;
                }
                S3Object object = candidate.getValue();
                s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(object.key()).build());
                log.warn("Deleted orphaned original {} ({} bytes, stored {}): no upload refers to it",
                        object.key(), object.size(), object.lastModified());
                deleted++;
            }
        }
        return deleted;
    }

    /**
     * The upload id in a key such as {@code originals/{id}.wav}, or empty for a key this app did
     * not write. Such a file is left alone: without an id, nothing says whose it is.
     */
    static Optional<UUID> uploadIdOf(String key) {
        String name = key.substring(PREFIX.length());
        int dot = name.lastIndexOf('.');
        if (dot < 0) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(name.substring(0, dot)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

}
