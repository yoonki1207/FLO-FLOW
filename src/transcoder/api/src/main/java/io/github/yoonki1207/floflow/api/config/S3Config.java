package io.github.yoonki1207.floflow.api.config;

import io.github.yoonki1207.floflow.api.service.IngestBatchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketLifecycleConfiguration;
import software.amazon.awssdk.services.s3.model.Event;
import software.amazon.awssdk.services.s3.model.ExpirationStatus;
import software.amazon.awssdk.services.s3.model.FilterRule;
import software.amazon.awssdk.services.s3.model.LifecycleExpiration;
import software.amazon.awssdk.services.s3.model.LifecycleRule;
import software.amazon.awssdk.services.s3.model.LifecycleRuleFilter;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NotificationConfiguration;
import software.amazon.awssdk.services.s3.model.NotificationConfigurationFilter;
import software.amazon.awssdk.services.s3.model.PutBucketLifecycleConfigurationRequest;
import software.amazon.awssdk.services.s3.model.PutBucketNotificationConfigurationRequest;
import software.amazon.awssdk.services.s3.model.QueueConfiguration;
import software.amazon.awssdk.services.s3.model.S3KeyFilter;

@Configuration
@EnableConfigurationProperties({S3Properties.class, IngestProperties.class})
public class S3Config {

    private static final Logger log = LoggerFactory.getLogger(S3Config.class);

    @Bean
    S3Client s3Client(S3Properties properties) {
        return S3Client.builder()
                .endpointOverride(properties.endpoint())
                .region(Region.of(properties.region()))
                .credentialsProvider(credentials(properties))
                // MinIO serves a bucket at http://host/bucket, not http://bucket.host. AWS S3
                // accepts this form as well.
                .forcePathStyle(true)
                .build();
    }

    /**
     * The key in the settings when there is one, as for the local MinIO. On EKS the setting is
     * empty: there EKS Pod Identity hands the pod temporary credentials, and the SDK's default
     * chain finds them.
     */
    static AwsCredentialsProvider credentials(S3Properties properties) {
        if (StringUtils.hasText(properties.accessKey())) {
            return StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(properties.accessKey(), properties.secretKey()));
        }
        return DefaultCredentialsProvider.builder().build();
    }

    /** Finish before context refresh starts the cleanup tasks, even on an empty MinIO. */
    @Bean
    SmartInitializingSingleton createBucketIfMissing(S3Client s3Client, S3Properties properties) {
        return () -> {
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

    /**
     * Prepares the bucket distributors upload batches to. Runs once at startup and sets the same
     * rules every time, so it does not matter whether they were there before.
     *
     * <p>If the storage has no place to send events to under the configured name, the last step
     * fails and the app does not start. That is on purpose: without the events no batch would ever
     * be noticed, and nothing would say so.
     */
    @Bean
    ApplicationRunner prepareIngestBucket(S3Client s3Client, S3Properties storage, IngestProperties properties) {
        return args -> {
            String bucket = properties.bucket();
            // The rule set below deletes every file of this bucket some days after its upload.
            // On the bucket of the originals and the transcoded files it would delete those.
            if (bucket.equals(storage.bucket())) {
                throw new IllegalStateException("ingest.bucket and storage.s3.bucket are both '" + bucket
                        + "'. Files in the ingest bucket expire, so it must be a bucket of its own.");
            }
            try {
                s3Client.headBucket(request -> request.bucket(bucket));
            } catch (NoSuchBucketException e) {
                s3Client.createBucket(request -> request.bucket(bucket));
                log.info("Created bucket '{}'", bucket);
            }

            // The storage itself deletes each file some days after its upload. That clears away
            // batches that were taken in and batches that were never finished alike.
            LifecycleRule expireOldFiles = LifecycleRule.builder()
                    .id("expire-old-files")
                    .status(ExpirationStatus.ENABLED)
                    // An empty prefix: the rule covers every file in the bucket.
                    .filter(LifecycleRuleFilter.builder().prefix("").build())
                    .expiration(LifecycleExpiration.builder().days(properties.retentionDays()).build())
                    .build();
            s3Client.putBucketLifecycleConfiguration(PutBucketLifecycleConfigurationRequest.builder()
                    .bucket(bucket)
                    .lifecycleConfiguration(BucketLifecycleConfiguration.builder().rules(expireOldFiles).build())
                    .build());

            // The storage sends an event whenever a file whose key ends in the signal file's name
            // is created, by any kind of upload. No other file of a batch raises one.
            QueueConfiguration signalFileCreated = QueueConfiguration.builder()
                    .queueArn(properties.eventsTargetArn())
                    .events(Event.S3_OBJECT_CREATED)
                    .filter(NotificationConfigurationFilter.builder()
                            .key(S3KeyFilter.builder()
                                    .filterRules(FilterRule.builder()
                                            // Written out in lower case: MinIO refuses "Suffix",
                                            // which is what the SDK's own constant sends.
                                            .name("suffix")
                                            .value("/" + IngestBatchService.SIGNAL_FILE)
                                            .build())
                                    .build())
                            .build())
                    .build();
            s3Client.putBucketNotificationConfiguration(PutBucketNotificationConfigurationRequest.builder()
                    .bucket(bucket)
                    .notificationConfiguration(NotificationConfiguration.builder()
                            .queueConfigurations(signalFileCreated)
                            .build())
                    .build());
            log.info("Bucket '{}' is ready: files expire after {} days, signal files are reported to {}",
                    bucket, properties.retentionDays(), properties.eventsTargetArn());
        };
    }

}
