package io.github.yoonki1207.floflow.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.yoonki1207.floflow.api.config.S3Properties;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Runs the whole app against real MySQL, RabbitMQ, and MinIO containers.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ApiApplicationTests {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    S3Client s3Client;

    @Autowired
    S3Properties s3Properties;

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
        byte[] content = "RIFF____WAVEfmt and some audio bytes".getBytes(StandardCharsets.US_ASCII);
        var file = new MockMultipartFile("file", "sample.wav", null, content);

        String body = mockMvc.perform(multipart("/api/v1/uploads").file(file))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");

        byte[] stored = s3Client.getObjectAsBytes(request -> request
                        .bucket(s3Properties.bucket())
                        .key("originals/" + id + ".wav"))
                .asByteArray();
        assertThat(stored).isEqualTo(content);
    }

}
