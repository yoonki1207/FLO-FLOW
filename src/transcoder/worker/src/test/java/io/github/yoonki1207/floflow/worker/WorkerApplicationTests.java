package io.github.yoonki1207.floflow.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import io.github.yoonki1207.floflow.common.UploadValidationResult;
import io.github.yoonki1207.floflow.worker.config.S3Properties;
import java.nio.file.Path;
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

/**
 * Runs the whole worker against real RabbitMQ and MinIO containers and the real ffprobe. The
 * test plays the api: it stores a file, asks for a check, and reads the verdict.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class WorkerApplicationTests {

    @Autowired
    RabbitTemplate rabbitTemplate;

    @Autowired
    S3Client s3Client;

    @Autowired
    S3Properties s3Properties;

    @TempDir
    Path directory;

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
    void acceptsAStoredPcmWavFile() {
        UUID id = UUID.randomUUID();
        String key = store(id, TestAudio.tone(directory, "tone.wav"), "wav");

        rabbitTemplate.convertAndSend(UploadQueues.VALIDATION_REQUESTS, new UploadValidationRequest(id, key));

        assertThat(awaitResultFor(id)).isEqualTo(UploadValidationResult.valid(id));
    }

    @Test
    void rejectsAStoredWavFileThatDoesNotHoldPcm() {
        UUID id = UUID.randomUUID();
        String key = store(id, TestAudio.tone(directory, "tone.wav", "-c:a", "adpcm_ms"), "wav");

        rabbitTemplate.convertAndSend(UploadQueues.VALIDATION_REQUESTS, new UploadValidationRequest(id, key));

        assertThat(awaitResultFor(id)).isEqualTo(UploadValidationResult.invalid(id,
                "Expected PCM audio in a WAV file, but found adpcm_ms audio in a wav file."));
    }

    @Test
    void keepsTryingThroughAShortStorageOutage() throws InterruptedException {
        UUID id = UUID.randomUUID();
        String key = "originals/" + id + ".wav";
        Path file = TestAudio.tone(directory, "tone.wav");

        rabbitTemplate.convertAndSend(UploadQueues.VALIDATION_REQUESTS, new UploadValidationRequest(id, key));
        // Until the file is stored, every download fails, as it would while storage is down.
        Thread.sleep(5_000);
        store(id, file, "wav");

        assertThat(awaitResultFor(id)).isEqualTo(UploadValidationResult.valid(id));
    }

    @Test
    void movesARequestItCannotFinishToTheDeadLetterQueue() {
        UUID id = UUID.randomUUID();
        // No file was stored under this key, so every attempt to download it fails.
        UploadValidationRequest request = new UploadValidationRequest(id, "originals/" + id + ".wav");

        rabbitTemplate.convertAndSend(UploadQueues.VALIDATION_REQUESTS, request);

        // The worker retries for about 31 seconds, gives up, and rejects it; RabbitMQ then moves it
        // to the dead-letter queue.
        UploadValidationRequest deadLettered = rabbitTemplate.receiveAndConvert(
                UploadQueues.VALIDATION_REQUESTS_DLQ, 60_000, new ParameterizedTypeReference<>() {});
        assertThat(deadLettered).isEqualTo(request);
    }

    private String store(UUID id, Path file, String extension) {
        String key = "originals/" + id + "." + extension;
        s3Client.putObject(request -> request.bucket(s3Properties.bucket()).key(key), file);
        return key;
    }

    /** Reads verdicts until the one for this upload turns up. Other tests send verdicts too. */
    private UploadValidationResult awaitResultFor(UUID id) {
        for (int attempt = 0; attempt < 10; attempt++) {
            UploadValidationResult result = rabbitTemplate.receiveAndConvert(
                    UploadQueues.VALIDATION_RESULTS, 20_000, new ParameterizedTypeReference<>() {});
            if (result == null) {
                break;
            }
            if (result.uploadId().equals(id)) {
                return result;
            }
        }
        return fail("No verdict arrived for upload " + id);
    }

}
