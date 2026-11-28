package io.github.yoonki1207.floflow.api.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;

@Configuration
@EnableConfigurationProperties(S3Properties.class)
public class S3Config {

    private static final Logger log = LoggerFactory.getLogger(S3Config.class);

    @Bean
    S3Client s3Client(S3Properties properties) {
        return S3Client.builder()
                .endpointOverride(properties.endpoint())
                .region(Region.of(properties.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())))
                // MinIO serves a bucket at http://host/bucket, not http://bucket.host.
                .forcePathStyle(true)
                .build();
    }

    /** Runs once at startup, so the app fails fast if it cannot reach its storage. */
    @Bean
    ApplicationRunner createBucketIfMissing(S3Client s3Client, S3Properties properties) {
        return args -> {
            String bucket = properties.bucket();
            try {
                s3Client.headBucket(request -> request.bucket(bucket));
            } catch (NoSuchBucketException e) {
                s3Client.createBucket(request -> request.bucket(bucket));
                log.info("Created bucket '{}'", bucket);
            }
            log.info("Bucket '{}' is ready at {}", bucket, properties.endpoint());
        };
    }

}
