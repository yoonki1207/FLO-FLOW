package io.github.yoonki1207.floflow.worker;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class WorkerApplicationTests {

    @Test
    void contextLoads() {
    }

}
