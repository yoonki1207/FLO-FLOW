package io.github.yoonki1207.floflow.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.fail;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import io.github.yoonki1207.floflow.common.UploadValidationResult;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Runs the whole app against real MySQL, RabbitMQ, and MinIO containers. No worker runs here,
 * so where a worker is needed the test plays its part.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ApiApplicationTests {

    private static final byte[] WAV = "RIFF____WAVEfmt and some audio bytes".getBytes(StandardCharsets.US_ASCII);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    S3Client s3Client;

    @Autowired
    S3Properties s3Properties;

    @Autowired
    RabbitTemplate rabbitTemplate;

    @Test
    void contextLoads() {
    }

    @Test
    void createsTheBucketOnStartup() {
        assertThatCode(() -> s3Client.headBucket(request -> request.bucket(s3Properties.bucket())))
                .doesNotThrowAnyException();
    }

    @Test
    void storesAnUploadedFile() throws Exception {
        String id = upload("sample.wav");

        byte[] stored = s3Client.getObjectAsBytes(request -> request
                        .bucket(s3Properties.bucket())
                        .key("originals/" + id + ".wav"))
                .asByteArray();
        assertThat(stored).isEqualTo(WAV);
    }

    @Test
    void listsUploadsNewestFirst() throws Exception {
        String older = upload("older.wav");
        String newer = upload("newer.wav");

        // Other tests share this database, so look only at the two newest rows.
        mockMvc.perform(get("/api/v1/uploads"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(newer))
                .andExpect(jsonPath("$[0].filename").value("newer.wav"))
                .andExpect(jsonPath("$[0].size").value(WAV.length))
                .andExpect(jsonPath("$[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$[1].id").value(older));
    }

    @Test
    void asksTheWorkerToCheckEachUpload() throws Exception {
        String id = upload("sample.wav");

        UploadValidationRequest request = awaitRequestFor(UUID.fromString(id));

        assertThat(request.objectKey()).isEqualTo("originals/" + id + ".wav");
    }

    @Test
    void recordsTheWorkersVerdict() throws Exception {
        String accepted = upload("good.wav");
        String rejected = upload("bad.wav");
        mockMvc.perform(get("/api/v1/uploads/" + accepted))
                .andExpect(jsonPath("$.status").value("PENDING"));

        rabbitTemplate.convertAndSend(UploadQueues.VALIDATION_RESULTS,
                UploadValidationResult.valid(UUID.fromString(accepted)));
        rabbitTemplate.convertAndSend(UploadQueues.VALIDATION_RESULTS,
                UploadValidationResult.invalid(UUID.fromString(rejected), "Not PCM."));

        // The verdicts arrive on another thread, so keep checking until they have been recorded.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            mockMvc.perform(get("/api/v1/uploads/" + accepted))
                    .andExpect(jsonPath("$.status").value("READY"));
            mockMvc.perform(get("/api/v1/uploads/" + rejected))
                    .andExpect(jsonPath("$.status").value("REJECTED"))
                    .andExpect(jsonPath("$.failureReason").value("Not PCM."));
        });
    }

    /** Uploads a file through the API and returns the id it was given. */
    private String upload(String filename) throws Exception {
        String body = mockMvc.perform(multipart("/api/v1/uploads")
                        .file(new MockMultipartFile("file", filename, null, WAV)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    /** Reads requests until the one for this upload turns up. Other tests upload files too. */
    private UploadValidationRequest awaitRequestFor(UUID id) {
        for (int attempt = 0; attempt < 20; attempt++) {
            UploadValidationRequest request = rabbitTemplate.receiveAndConvert(
                    UploadQueues.VALIDATION_REQUESTS, 5_000, new ParameterizedTypeReference<>() {});
            if (request == null) {
                break;
            }
            if (request.uploadId().equals(id)) {
                return request;
            }
        }
        return fail("No validation request was sent for upload " + id);
    }

}
