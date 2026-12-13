package io.github.yoonki1207.floflow.worker.service;

import io.github.yoonki1207.floflow.common.CoverRequest;
import io.github.yoonki1207.floflow.common.CoverResult;
import io.github.yoonki1207.floflow.worker.config.S3Properties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;
import software.amazon.awssdk.services.s3.S3Client;

@Service
public class CoverService {

    private static final Logger log = LoggerFactory.getLogger(CoverService.class);

    private final S3Client s3Client;
    private final String bucket;
    private final CoverEncoder encoder;

    public CoverService(S3Client s3Client, S3Properties properties, CoverEncoder encoder) {
        this.s3Client = s3Client;
        this.bucket = properties.bucket();
        this.encoder = encoder;
    }

    /** Each attempt uses its own local files and the same two keys in object storage. */
    public CoverResult process(CoverRequest request) {
        Path directory = null;
        try {
            directory = Files.createTempDirectory("album-cover-");
            Path original = directory.resolve("original");
            // The ingest object may have changed between listing and copying. S3 byte ranges
            // are inclusive, so one byte beyond the limit suffices to detect a larger file.
            s3Client.getObject(get -> get.bucket(bucket).key(request.originalKey())
                    .range("bytes=0-" + CoverRequest.MAX_BYTES), original);
            if (Files.size(original) > CoverRequest.MAX_BYTES) {
                return new CoverResult(request.coverId(), CoverResult.Status.REJECTED, null, null,
                        "The cover exceeds the 10 MiB limit.");
            }

            CoverResult result = encoder.encode(request, original);
            if (result.status() == CoverResult.Status.SUCCEEDED) {
                for (int size : CoverEncoder.SIZES) {
                    String key = CoverRequest.processedKey(request.coverId(), size);
                    s3Client.putObject(put -> put.bucket(bucket).key(key).contentType("image/webp"),
                            directory.resolve(size + ".webp"));
                }
            }
            return result;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            try {
                FileSystemUtils.deleteRecursively(directory);
            } catch (IOException e) {
                log.warn("Could not clean up cover directory {}", directory, e);
            }
        }
    }

}
