package io.github.yoonki1207.floflow.api.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * The client for the SQS queue AWS S3 sends the ingest bucket's events to. Only on AWS, where
 * {@code ingest.events-queue-url} is set; locally the events come through RabbitMQ and there is no
 * SQS.
 */
@Configuration
@ConditionalOnProperty(prefix = "ingest", name = "events-queue-url")
public class SqsConfig {

    @Bean
    SqsClient sqsClient(S3Properties storage) {
        return SqsClient.builder()
                // The queue is in the bucket's region.
                .region(Region.of(storage.region()))
                // EKS Pod Identity hands the pod temporary credentials, and the default chain finds them.
                .credentialsProvider(DefaultCredentialsProvider.builder().build())
                .build();
    }

}
