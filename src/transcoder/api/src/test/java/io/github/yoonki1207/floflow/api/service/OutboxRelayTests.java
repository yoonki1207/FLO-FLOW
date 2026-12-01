package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.api.domain.OutboxMessage;
import io.github.yoonki1207.floflow.api.repository.OutboxMessageRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The broker is a stand-in here: each test decides how it answers a publish.
 */
class OutboxRelayTests {

    private final OutboxMessageRepository repository = mock(OutboxMessageRepository.class);
    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final OutboxRelay relay = new OutboxRelay(repository, rabbitTemplate);

    private final OutboxMessage first = message(1L, "{\"n\":1}");
    private final OutboxMessage second = message(2L, "{\"n\":2}");

    @Test
    void publishesEachMessageAndMarksItOnceTheBrokerConfirms() {
        when(repository.findTop100ByPublishedAtIsNullOrderByIdAsc()).thenReturn(List.of(first, second));
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(true, null)));

        int published = relay.relayPending();

        assertThat(published).isEqualTo(2);
        assertThat(first.getPublishedAt()).isNotNull();
        assertThat(second.getPublishedAt()).isNotNull();
        verify(repository).save(first);
        verify(repository).save(second);
    }

    @Test
    void sendsAPersistentJsonMessageTheConsumerCanRead() {
        when(repository.findTop100ByPublishedAtIsNullOrderByIdAsc()).thenReturn(List.of(first));
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(true, null)));

        relay.relayPending();

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq(""), eq("some.queue"), sent.capture(), any(CorrelationData.class));
        MessageProperties properties = sent.getValue().getMessageProperties();
        assertThat(new String(sent.getValue().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"n\":1}");
        assertThat(properties.getContentType()).isEqualTo(MessageProperties.CONTENT_TYPE_JSON);
        assertThat(properties.getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat((String) properties.getHeader(OutboxRelay.TYPE_ID_HEADER)).isEqualTo("com.example.Payload");
    }

    @Test
    void keepsAMessageTheBrokerRefused() {
        when(repository.findTop100ByPublishedAtIsNullOrderByIdAsc()).thenReturn(List.of(first));
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(false, "nack")));

        assertThat(relay.relayPending()).isZero();
        assertThat(first.getPublishedAt()).isNull();
        verify(repository, never()).save(any());
    }

    @Test
    void keepsAMessageNoQueueAccepted() {
        when(repository.findTop100ByPublishedAtIsNullOrderByIdAsc()).thenReturn(List.of(first));
        // The broker confirms an unroutable message too; only the returned message gives it away.
        brokerAnswers(correlation -> {
            correlation.setReturned(new ReturnedMessage(new Message(new byte[0]), 312, "NO_ROUTE", "", "some.queue"));
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
        });

        assertThat(relay.relayPending()).isZero();
        assertThat(first.getPublishedAt()).isNull();
    }

    @Test
    void stillSendsTheRestWhenOneMessageIsRefused() {
        when(repository.findTop100ByPublishedAtIsNullOrderByIdAsc()).thenReturn(List.of(first, second));
        brokerAnswers(correlation -> correlation.getFuture().complete(
                new CorrelationData.Confirm(!"1".equals(correlation.getId()), "nack")));

        assertThat(relay.relayPending()).isEqualTo(1);
        assertThat(first.getPublishedAt()).isNull();
        assertThat(second.getPublishedAt()).isNotNull();
    }

    @Test
    void stopsAndKeepsEverythingWhenTheBrokerIsUnreachable() {
        when(repository.findTop100ByPublishedAtIsNullOrderByIdAsc()).thenReturn(List.of(first, second));
        doThrow(new AmqpConnectException(new java.net.ConnectException("Connection refused")))
                .when(rabbitTemplate).send(any(), any(), any(Message.class), any(CorrelationData.class));

        assertThat(relay.relayPending()).isZero();
        assertThat(first.getPublishedAt()).isNull();
        assertThat(second.getPublishedAt()).isNull();
        // It does not try the second message: it would fail the same way.
        verify(rabbitTemplate, times(1)).send(any(), any(), any(Message.class), any(CorrelationData.class));
    }

    /** Makes the stand-in broker answer every publish by running the given code on its correlation. */
    private void brokerAnswers(Consumer<CorrelationData> answer) {
        doAnswer(call -> {
            answer.accept(call.getArgument(3));
            return null;
        }).when(rabbitTemplate).send(any(), any(), any(Message.class), any(CorrelationData.class));
    }

    private static OutboxMessage message(long id, String payload) {
        OutboxMessage message = new OutboxMessage("some.queue", "com.example.Payload", payload, Instant.now());
        ReflectionTestUtils.setField(message, "id", id);
        return message;
    }

}
