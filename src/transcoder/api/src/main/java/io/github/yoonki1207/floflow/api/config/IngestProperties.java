package io.github.yoonki1207.floflow.api.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * The {@code ingest} settings from application.yaml, for the batches distributors upload to
 * storage themselves.
 *
 * @param bucket the bucket distributors upload to
 * @param retentionDays how many days after its upload a file in that bucket is deleted
 * @param eventsTargetArn the storage's name for the place it sends the bucket's events to
 * @param maxFileSize the largest audio file accepted
 */
@ConfigurationProperties("ingest")
public record IngestProperties(String bucket, int retentionDays, String eventsTargetArn, DataSize maxFileSize) {
}
