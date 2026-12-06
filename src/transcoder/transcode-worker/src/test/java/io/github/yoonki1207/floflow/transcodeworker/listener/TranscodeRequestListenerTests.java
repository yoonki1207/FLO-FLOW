package io.github.yoonki1207.floflow.transcodeworker.listener;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.TranscodeRequest;
import io.github.yoonki1207.floflow.common.TranscodeResult;
import io.github.yoonki1207.floflow.transcodeworker.service.TranscodeService;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * The broker is a stand-in here: each test decides how it answers the result. The real broker's
 * confirm is covered by TranscodeWorkerApplicationTests.
 */
class TranscodeRequestListenerTests {

    private final TranscodeService transcodeService = mock(TranscodeService.class);
    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final TranscodeRequestListener listener = new TranscodeRequestListener(transcodeService, rabbitTemplate);

    private final UUID jobId = UUID.randomUUID();
    private final UUID uploadId = UUID.randomUUID();
    private final TranscodeRequest request = new TranscodeRequest(
            jobId, uploadId, "originals/" + uploadId + ".wav", "hls/" + uploadId + "/" + jobId + "/");
    private final TranscodeResult result = new TranscodeResult(jobId, "hls/" + uploadId + "/" + jobId + "/master.m3u8");

    @BeforeEach
    void transcodeSucceeds() {
        when(transcodeService.transcode(request)).thenReturn(result);
    }

    @Test
    void finishesOnceRabbitMqConfirmsTheResult() {
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(true, null)));

        assertThatCode(() -> listener.onRequest(request)).doesNotThrowAnyException();
    }

    @Test
    void failsWhenRabbitMqRefusesTheResult() {
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(false, "nack")));

        assertThatThrownBy(() -> listener.onRequest(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("refused");
    }

    @Test
    void failsWhenNoQueueTakesTheResult() {
        // The broker confirms an unroutable message too; only the returned message gives it away.
        brokerAnswers(correlation -> {
            correlation.setReturned(new ReturnedMessage(new Message(new byte[0]), 312, "NO_ROUTE", "", TranscodeQueues.RESULTS));
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
        });

        assertThatThrownBy(() -> listener.onRequest(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No queue took the result");
    }

    /** Makes the stand-in broker answer the result by running the given code on its correlation. */
    private void brokerAnswers(Consumer<CorrelationData> answer) {
        doAnswer(call -> {
            answer.accept(call.getArgument(2));
            return null;
        }).when(rabbitTemplate).convertAndSend(eq(TranscodeQueues.RESULTS), eq((Object) result), any(CorrelationData.class));
    }

}
