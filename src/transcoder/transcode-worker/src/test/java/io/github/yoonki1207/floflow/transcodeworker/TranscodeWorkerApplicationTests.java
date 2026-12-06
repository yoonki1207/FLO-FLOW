package io.github.yoonki1207.floflow.transcodeworker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.TranscodeRequest;
import io.github.yoonki1207.floflow.common.TranscodeResult;
import io.github.yoonki1207.floflow.transcodeworker.config.S3Properties;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * Runs the whole transcode worker against real RabbitMQ and MinIO containers and the real
 * ffmpeg. The test plays the api: it stores an original, asks for a transcode, and reads the
 * result.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class TranscodeWorkerApplicationTests {

    @Autowired
    RabbitTemplate rabbitTemplate;

    @Autowired
    S3Client s3Client;

    @Autowired
    S3Properties s3Properties;

    @TempDir
    Path directory;

    /** The api creates the bucket in real use. */
    @BeforeEach
    void createBucketIfMissing() {
        try {
            s3Client.headBucket(request -> request.bucket(s3Properties.bucket()));
        } catch (NoSuchBucketException e) {
            s3Client.createBucket(request -> request.bucket(s3Properties.bucket()));
        }
    }

    @Test
    void contextLoads() {
    }

    @Test
    void storesTheHlsFilesAndReportsWhereTheMasterPlaylistIs() {
        UUID uploadId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        String originalKey = "originals/" + uploadId + ".wav";
        s3Client.putObject(request -> request.bucket(s3Properties.bucket()).key(originalKey),
                TestAudio.tone(directory, "tone.wav"));
        // The same layout the api picks: hls/{uploadId}/{jobId}/.
        String prefix = "hls/" + uploadId + "/" + jobId + "/";

        rabbitTemplate.convertAndSend(TranscodeQueues.REQUESTS, new TranscodeRequest(jobId, uploadId, originalKey, prefix));

        assertThat(awaitResultFor(jobId)).isEqualTo(new TranscodeResult(jobId, prefix + "master.m3u8"));
        // The 13-second tone gives three segments per bitrate; each bitrate also has an init file.
        assertThat(storedKeys(prefix)).containsExactlyInAnyOrder(
                prefix + "master.m3u8",
                prefix + "64k/index.m3u8", prefix + "64k/init_0.mp4",
                prefix + "64k/segment_000.m4s", prefix + "64k/segment_001.m4s", prefix + "64k/segment_002.m4s",
                prefix + "128k/index.m3u8", prefix + "128k/init_1.mp4",
                prefix + "128k/segment_000.m4s", prefix + "128k/segment_001.m4s", prefix + "128k/segment_002.m4s",
                prefix + "256k/index.m3u8", prefix + "256k/init_2.mp4",
                prefix + "256k/segment_000.m4s", prefix + "256k/segment_001.m4s", prefix + "256k/segment_002.m4s");
        assertThat(storedContentType(prefix + "master.m3u8")).isEqualTo("application/vnd.apple.mpegurl");
        assertThat(storedContentType(prefix + "128k/index.m3u8")).isEqualTo("application/vnd.apple.mpegurl");
        assertThat(storedContentType(prefix + "128k/init_1.mp4")).isEqualTo("audio/mp4");
        assertThat(storedContentType(prefix + "128k/segment_000.m4s")).isEqualTo("audio/mp4");
    }

    @Test
    void movesARequestItCannotFinishToTheDeadLetterQueue() {
        UUID uploadId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        String prefix = "hls/" + uploadId + "/" + jobId + "/";
        // No original was stored under this key, so every attempt to download it fails.
        TranscodeRequest request = new TranscodeRequest(jobId, uploadId, "originals/" + uploadId + ".wav", prefix);

        rabbitTemplate.convertAndSend(TranscodeQueues.REQUESTS, request);

        // The worker retries for about 31 seconds, gives up, and rejects it; RabbitMQ then moves
        // it to the dead-letter queue.
        TranscodeRequest deadLettered = rabbitTemplate.receiveAndConvert(
                TranscodeQueues.REQUESTS_DLQ, 60_000, new ParameterizedTypeReference<>() {});
        assertThat(deadLettered).isEqualTo(request);
        assertThat(storedKeys(prefix)).isEmpty();
    }

    private String storedContentType(String key) {
        return s3Client.headObject(request -> request.bucket(s3Properties.bucket()).key(key)).contentType();
    }

    private List<String> storedKeys(String prefix) {
        return s3Client.listObjectsV2(request -> request.bucket(s3Properties.bucket()).prefix(prefix))
                .contents().stream()
                .map(S3Object::key)
                .toList();
    }

    /** Reads results until the one for this job turns up. Other tests send results too. */
    private TranscodeResult awaitResultFor(UUID jobId) {
        for (int attempt = 0; attempt < 10; attempt++) {
            TranscodeResult result = rabbitTemplate.receiveAndConvert(
                    TranscodeQueues.RESULTS, 20_000, new ParameterizedTypeReference<>() {});
            if (result == null) {
                break;
            }
            if (result.jobId().equals(jobId)) {
                return result;
            }
        }
        return fail("No result arrived for transcode job " + jobId);
    }

}
