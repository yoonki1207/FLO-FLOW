package io.github.yoonki1207.floflow.api;

import static org.assertj.core.api.Assertions.assertThatCode;

import io.github.yoonki1207.floflow.api.config.S3Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import software.amazon.awssdk.services.s3.S3Client;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ApiApplicationTests {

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

}
