package io.github.yoonki1207.floflow.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import io.github.yoonki1207.floflow.common.CoverQueues;
import io.github.yoonki1207.floflow.common.CoverRequest;
import io.github.yoonki1207.floflow.common.CoverResult;
import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import io.github.yoonki1207.floflow.common.UploadValidationResult;
import io.github.yoonki1207.floflow.worker.config.S3Properties;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import javax.imageio.ImageIO;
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
 * Runs the whole worker against real RabbitMQ and MinIO containers, ffprobe and cwebp. The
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
    void storesWebpCoversBeforeReportingSuccess() throws Exception {
        UUID id = UUID.randomUUID();
        String key = "covers/originals/" + id + ".png";
        Path file = directory.resolve("cover.png");
        ImageIO.write(new BufferedImage(600, 600, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        CoverRequest request = new CoverRequest(id, key);
        rabbitTemplate.convertAndSend(CoverQueues.REQUESTS, request);
        // The original is temporarily unavailable. Once it appears the retry must succeed,
        // and replaying the same request must produce the same result at the same keys.
        Thread.sleep(1_500);
        s3Client.putObject(put -> put.bucket(s3Properties.bucket()).key(key), file);
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt == 1) {
                rabbitTemplate.convertAndSend(CoverQueues.REQUESTS, request);
            }
            assertThat(awaitCoverResult()).isEqualTo(new CoverResult(id, CoverResult.Status.SUCCEEDED,
                    600, 600, null));
            for (int size : new int[] {150, 500}) {
                String output = "covers/processed/" + id + "/" + size + ".webp";
                assertThat(s3Client.headObject(head -> head.bucket(s3Properties.bucket()).key(output))
                        .contentType()).isEqualTo("image/webp");
            }
        }
    }

    @Test
    void rejectsAnUnreadableCoverWithoutStoringAnyVariants() throws Exception {
        UUID id = UUID.randomUUID();
        String key = "covers/originals/" + id + ".jpg";
        Path file = Files.writeString(directory.resolve("cover.jpg"), "not an image");
        s3Client.putObject(put -> put.bucket(s3Properties.bucket()).key(key), file);

        rabbitTemplate.convertAndSend(CoverQueues.REQUESTS, new CoverRequest(id, key));

        CoverResult result = awaitCoverResult();
        assertThat(result.coverId()).isEqualTo(id);
        assertThat(result.status()).isEqualTo(CoverResult.Status.REJECTED);
        assertThat(result.failureReason()).isNotBlank();
        assertThat(s3Client.listObjectsV2(list -> list.bucket(s3Properties.bucket())
                .prefix("covers/processed/" + id + "/")).contents()).isEmpty();
    }

    @Test
    void rejectsAFileThatGrewPastTheLimitAfterIngestListedIt() throws Exception {
        UUID id = UUID.randomUUID();
        String key = "covers/originals/" + id + ".png";
        Path file = directory.resolve("cover.png");
        ImageIO.write(new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        try (var channel = Files.newByteChannel(file, StandardOpenOption.WRITE)) {
            channel.position(10L * 1024 * 1024).write(ByteBuffer.wrap(new byte[4]));
        }
        s3Client.putObject(put -> put.bucket(s3Properties.bucket()).key(key), file);

        rabbitTemplate.convertAndSend(CoverQueues.REQUESTS, new CoverRequest(id, key));

        CoverResult result = awaitCoverResult();
        assertThat(result.status()).isEqualTo(CoverResult.Status.REJECTED);
        assertThat(result.failureReason()).contains("10 MiB");
    }

    private CoverResult awaitCoverResult() {
        return rabbitTemplate.receiveAndConvert(CoverQueues.RESULTS, 15_000, new ParameterizedTypeReference<>() {});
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
        // Neither file was stored, so every attempt to download them fails.
        UploadValidationRequest request = new UploadValidationRequest(id, "originals/" + id + ".wav");
        CoverRequest cover = new CoverRequest(id, "covers/originals/" + id + ".png");

        rabbitTemplate.convertAndSend(UploadQueues.VALIDATION_REQUESTS, request);
        rabbitTemplate.convertAndSend(CoverQueues.REQUESTS, cover);

        // The worker retries for about 31 seconds, gives up, and rejects it; RabbitMQ then moves it
        // to the dead-letter queue.
        UploadValidationRequest deadLettered = rabbitTemplate.receiveAndConvert(
                UploadQueues.VALIDATION_REQUESTS_DLQ, 60_000, new ParameterizedTypeReference<>() {});
        assertThat(deadLettered).isEqualTo(request);
        CoverRequest deadLetteredCover = rabbitTemplate.receiveAndConvert(
                CoverQueues.REQUESTS_DLQ, 60_000, new ParameterizedTypeReference<>() {});
        assertThat(deadLetteredCover).isEqualTo(cover);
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
