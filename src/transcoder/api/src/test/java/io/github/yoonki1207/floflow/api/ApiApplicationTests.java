package io.github.yoonki1207.floflow.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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

        String id = upload("sample.wav", content);

        byte[] stored = s3Client.getObjectAsBytes(request -> request
                        .bucket(s3Properties.bucket())
                        .key("originals/" + id + ".wav"))
                .asByteArray();
        assertThat(stored).isEqualTo(content);
    }

    @Test
    void listsUploadsNewestFirst() throws Exception {
        byte[] content = "RIFF____WAVEfmt ".getBytes(StandardCharsets.US_ASCII);
        String older = upload("older.wav", content);
        String newer = upload("newer.wav", content);

        // Other tests share this database, so look only at the two newest rows.
        mockMvc.perform(get("/api/v1/uploads"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(newer))
                .andExpect(jsonPath("$[0].filename").value("newer.wav"))
                .andExpect(jsonPath("$[0].size").value(content.length))
                .andExpect(jsonPath("$[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$[1].id").value(older));
    }

    /** Uploads a file through the API and returns the id it was given. */
    private String upload(String filename, byte[] content) throws Exception {
        String body = mockMvc.perform(multipart("/api/v1/uploads")
                        .file(new MockMultipartFile("file", filename, null, content)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

}
