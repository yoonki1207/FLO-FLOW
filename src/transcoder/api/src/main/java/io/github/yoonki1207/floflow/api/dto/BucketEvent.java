package io.github.yoonki1207.floflow.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * What the storage sends when a file is created in a bucket: MinIO through RabbitMQ locally, AWS
 * S3 through SQS on AWS. Both send a list of records in the format S3 defines, and MinIO adds a
 * few fields of its own around it. The message has many more fields; the api reads only the
 * bucket's name and the file's key of each record.
 *
 * <p>S3 also sends a test message each time a bucket's event settings are set, which the api does
 * at every start. It has no records, so its list is empty.
 *
 * @param records one entry per file, or {@code null} in the test message
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BucketEvent(@JsonProperty("Records") List<Entry> records) {

    /**
     * Each file's bucket name, a slash, and its key, exactly as it was uploaded. The record holds
     * the key URL-encoded, a space as "+", so it is decoded here.
     */
    public List<String> paths() {
        if (records == null) {
            return List.of();
        }
        return records.stream()
                .map(entry -> entry.s3().bucket().name() + "/"
                        + URLDecoder.decode(entry.s3().object().key(), StandardCharsets.UTF_8))
                .toList();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Entry(S3 s3) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record S3(Bucket bucket, StoredObject object) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Bucket(String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StoredObject(String key) {
    }

}
