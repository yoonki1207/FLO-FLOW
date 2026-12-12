package io.github.yoonki1207.floflow.transcodeworker;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.TranscodeRequest;
import io.github.yoonki1207.floflow.common.TranscodeResult;
import io.github.yoonki1207.floflow.transcodeworker.service.TranscodeService;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class TranscodeShutdownTests {

    @MockitoBean
    TranscodeService transcodeService;

    @Autowired
    RabbitTemplate rabbitTemplate;

    @Autowired
    RabbitListenerEndpointRegistry listeners;

    @Test
    void finishesAndAcknowledgesTheCurrentRequestWhenScalingDown() throws InterruptedException {
        UUID jobId = UUID.randomUUID();
        TranscodeRequest request = new TranscodeRequest(jobId, UUID.randomUUID(), "original.wav", "hls/");
        TranscodeResult result = new TranscodeResult(jobId, "hls/master.m3u8");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CountDownLatch stopped = new CountDownLatch(1);
        when(transcodeService.transcode(request)).thenAnswer(call -> {
            started.countDown();
            assertThat(finish.await(20, SECONDS)).isTrue();
            return result;
        });

        rabbitTemplate.convertAndSend(TranscodeQueues.REQUESTS, request);
        try {
            assertThat(started.await(10, SECONDS)).isTrue();
            listeners.stop(stopped::countDown);
            // Keep the job busy past Spring AMQP's default five-second shutdown timeout.
            assertThat(stopped.await(7, SECONDS)).isFalse();
        } finally {
            finish.countDown();
        }
        assertThat(stopped.await(10, SECONDS)).isTrue();
        TranscodeResult reported = rabbitTemplate.receiveAndConvert(
                TranscodeQueues.RESULTS, 5_000, new ParameterizedTypeReference<>() {});
        assertThat(reported).isEqualTo(result);
        assertThat(rabbitTemplate.receive(TranscodeQueues.REQUESTS)).isNull();
    }
}
