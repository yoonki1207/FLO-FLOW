package io.github.yoonki1207.floflow.api.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * One audio file or album cover, either sent over HTTP or uploaded to the ingest bucket.
 */
public sealed interface DeliveredFile {

    /** The name the sender gave the file. A release's tracks name their files by it. */
    String name();

    /** The file size in bytes. */
    long size();

    /** Store an original under a server-generated key without buffering the whole file. */
    default void store(S3Client s3Client, String bucket, String key) {
        switch (this) {
            case DeliveredFile.Sent sent -> {
                PutObjectRequest request = PutObjectRequest.builder().bucket(bucket).key(key).build();
                try (InputStream in = sent.part().getInputStream()) {
                    // Streams the file, so even a 1 GB upload is never held in memory.
                    s3Client.putObject(request, RequestBody.fromInputStream(in, sent.size()));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            // If the source changed, let the listener retry from a fresh listing and recheck the files.
            case DeliveredFile.InBucket dropped -> s3Client.copyObject(CopyObjectRequest.builder()
                    .sourceBucket(dropped.bucket())
                    .sourceKey(dropped.key())
                    .copySourceIfMatch(dropped.eTag())
                    .destinationBucket(bucket)
                    .destinationKey(key)
                    .build());
        }
    }

    /** A file that came as a part of an HTTP request. */
    record Sent(MultipartFile part) implements DeliveredFile {

        @Override
        public String name() {
            return part.getOriginalFilename();
        }

        @Override
        public long size() {
            return part.getSize();
        }

    }

    /**
     * A file a distributor uploaded to storage itself.
     *
     * @param bucket the bucket it was uploaded to
     * @param key its full key in that bucket
     * @param name its path below the release's {@code resources/} folder
     * @param eTag the ETag listed with the size, used for both the header check and the copy
     */
    record InBucket(String bucket, String key, String name, long size, String eTag) implements DeliveredFile {
    }

}
