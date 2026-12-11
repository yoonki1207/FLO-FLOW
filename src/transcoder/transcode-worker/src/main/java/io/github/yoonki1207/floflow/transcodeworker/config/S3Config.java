package io.github.yoonki1207.floflow.transcodeworker.config;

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

/**
 * The bucket is the one the api stores originals in, and the api creates it at startup, so this
 * app does not create it.
 */
@Configuration
@EnableConfigurationProperties(S3Properties.class)
public class S3Config {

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

}
