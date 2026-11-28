package io.github.yoonki1207.floflow.api.config;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code storage.s3} settings from application.yaml.
 *
 * @param endpoint where the S3 API is served
 * @param region the region name the client signs requests with
 * @param accessKey the account name
 * @param secretKey the account password
 * @param bucket the bucket this app stores files in
 */
@ConfigurationProperties("storage.s3")
public record S3Properties(URI endpoint, String region, String accessKey, String secretKey, String bucket) {
}
