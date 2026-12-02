package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;

/**
 * Deletes the originals of REJECTED uploads once their retention period ends. The file is of no
 * further use: the service will never process it, and checking it again gives the same verdict.
 * The row stays as the record of the upload and why it was rejected.
 *
 * <p>Only the api can decide this, because only the database knows an upload's status.
 */
@Service
public class RejectedOriginalCleanup {

    private static final Logger log = LoggerFactory.getLogger(RejectedOriginalCleanup.class);

    private final UploadRepository uploadRepository;
    private final S3Client s3Client;
    private final String bucket;
    private final Duration retention;

    public RejectedOriginalCleanup(UploadRepository uploadRepository, S3Client s3Client, S3Properties s3Properties,
            @Value("${upload.rejected.retention:365d}") Duration retention) {
        this.uploadRepository = uploadRepository;
        this.s3Client = s3Client;
        this.bucket = s3Properties.bucket();
        this.retention = retention;
    }

    /**
     * Deletes the originals of REJECTED uploads created more than the retention period ago, up
     * to 100 per run.
     *
     * <p>For each upload the file is deleted first and recorded second. If recording fails, the
     * next run deletes the file again, which S3 treats as success, and records it then. The other
     * order could record a deletion that then failed, and nothing would look for that file again.
     *
     * @return how many originals were deleted
     */
    @Scheduled(fixedDelayString = "${upload.rejected.cleanup-delay-ms:3600000}")
    public int deleteExpiredOriginals() {
        Instant cutoff = Instant.now().minus(retention);
        List<Upload> expired = uploadRepository
                .findTop100ByStatusAndCreatedAtBeforeAndOriginalDeletedAtIsNullOrderByCreatedAtAsc(UploadStatus.REJECTED, cutoff);

        for (Upload upload : expired) {
            String key = UploadService.originalKey(upload.getId(), upload.getFormat());
            // If storage fails, the exception ends this run. The scheduler logs it, and the next
            // run starts again from the uploads not yet recorded.
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
            uploadRepository.markOriginalDeleted(upload.getId(), Instant.now());
        }

        if (!expired.isEmpty()) {
            log.info("Deleted the originals of {} rejected upload(s) created before {}", expired.size(), cutoff);
        }
        return expired.size();
    }

}
