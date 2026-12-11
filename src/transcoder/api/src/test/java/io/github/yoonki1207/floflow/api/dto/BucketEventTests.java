package io.github.yoonki1207.floflow.api.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

class BucketEventTests {

    // Unknown fields fail, as in the app's own settings, so every field the storage adds must be ignored.
    private final JsonMapper jsonMapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    @Test
    void readsTheFileAnS3EventReports() {
        // The shape of an S3 event as SQS delivers it, shortened. S3 encodes the key: a space as
        // "+", a "+" as "%2B", and other characters as their UTF-8 bytes.
        String body = """
                {"Records": [{
                  "eventVersion": "2.1", "eventSource": "aws:s3", "awsRegion": "ap-northeast-2",
                  "eventTime": "2026-12-11T09:00:00.000Z", "eventName": "ObjectCreated:Put",
                  "userIdentity": {"principalId": "AWS:AIDAEXAMPLE"},
                  "s3": {
                    "s3SchemaVersion": "1.0", "configurationId": "signal-file",
                    "bucket": {"name": "ingest-test", "ownerIdentity": {"principalId": "A1"}, "arn": "arn:aws:s3:::ingest-test"},
                    "object": {"key": "dist/batch+1%2B2+%ED%95%9C/BatchComplete.json", "size": 30, "eTag": "e", "sequencer": "0A"}
                  }
                }]}
                """;

        BucketEvent event = jsonMapper.readValue(body, BucketEvent.class);

        assertThat(event.paths()).containsExactly("ingest-test/dist/batch 1+2 한/BatchComplete.json");
    }

    @Test
    void readsTheFileAMinioEventReports() {
        // MinIO puts its own fields around the records, and encodes the slashes in the key as well.
        String body = """
                {"EventName": "s3:ObjectCreated:Put", "Key": "ingest/dist/batch/BatchComplete.json",
                 "Records": [{
                   "eventVersion": "2.0", "eventSource": "minio:s3",
                   "s3": {
                     "bucket": {"name": "ingest", "arn": "arn:aws:s3:::ingest"},
                     "object": {"key": "dist%2Fbatch%2FBatchComplete.json", "size": 30}
                   },
                   "source": {"host": "172.18.0.1", "port": "", "userAgent": "MinIO"}
                 }]}
                """;

        BucketEvent event = jsonMapper.readValue(body, BucketEvent.class);

        assertThat(event.paths()).containsExactly("ingest/dist/batch/BatchComplete.json");
    }

    @Test
    void findsNoFileInTheTestMessageS3SendsWhenTheSettingsChange() {
        String body = """
                {"Service": "Amazon S3", "Event": "s3:TestEvent", "Time": "2026-12-11T09:00:00.000Z",
                 "Bucket": "ingest-test", "RequestId": "R1", "HostId": "H1"}
                """;

        BucketEvent event = jsonMapper.readValue(body, BucketEvent.class);

        assertThat(event.paths()).isEmpty();
    }

}
