package io.github.yoonki1207.floflow.api.service;

import org.springframework.web.multipart.MultipartFile;

/**
 * One audio file of a delivery, wherever it arrived. Both kinds get the same checks and end up
 * stored the same way; only how their bytes are reached differs, and {@link UploadService} is the
 * one place that tells them apart.
 */
public sealed interface DeliveredFile {

    /** The name the sender gave the file. A release's tracks name their files by it. */
    String name();

    /** The file size in bytes. */
    long size();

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
     */
    record InBucket(String bucket, String key, String name, long size) implements DeliveredFile {
    }

}
