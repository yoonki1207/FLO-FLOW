package io.github.yoonki1207.floflow.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.util.unit.DataSize;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.services.s3.S3Client;

class S3ConfigTests {

    @Test
    void refusesAnIngestBucketThatIsAlsoTheBucketOfTheOriginals() {
        // A stand-in that records calls instead of talking to real storage.
        S3Client s3Client = mock(S3Client.class);
        S3Properties storage = new S3Properties(null, null, null, null, "transcoder");
        IngestProperties ingest = new IngestProperties(
                "transcoder", 30, "arn:minio:sqs::INGEST:amqp", DataSize.ofGigabytes(1));

        ApplicationRunner prepare = new S3Config().prepareIngestBucket(s3Client, storage, ingest);

        assertThatThrownBy(() -> prepare.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("ingest.bucket and storage.s3.bucket are both 'transcoder'. "
                        + "Files in the ingest bucket expire, so it must be a bucket of its own.");
        // Nothing was asked of the storage: setting the rule would already be the harm.
        verifyNoInteractions(s3Client);
    }

    @Test
    void signsWithTheKeyInTheSettings() {
        S3Properties local = new S3Properties(null, "us-east-1", "transcoder", "transcoder-local", "transcoder");

        assertThat(S3Config.credentials(local)).isInstanceOf(StaticCredentialsProvider.class);
    }

    @Test
    void looksForCredentialsOfItsOwnWithoutAKeyInTheSettings() {
        // On EKS the key is set to an empty value, and Pod Identity provides the credentials.
        S3Properties onEks = new S3Properties(null, "ap-northeast-2", "", "", "transcoder");

        assertThat(S3Config.credentials(onEks)).isInstanceOf(DefaultCredentialsProvider.class);
    }

}
