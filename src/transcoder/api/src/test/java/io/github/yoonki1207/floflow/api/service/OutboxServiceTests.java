package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.github.yoonki1207.floflow.api.domain.OutboxMessage;
import io.github.yoonki1207.floflow.api.repository.OutboxMessageRepository;
import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;

class OutboxServiceTests {

    private final OutboxMessageRepository repository = mock(OutboxMessageRepository.class);
    private final OutboxService outbox = new OutboxService(repository, new JacksonJsonMessageConverter());

    @Test
    void savesTheMessageAsJsonWithItsTypeAndQueue() {
        UUID id = UUID.fromString("11111111-2222-3333-4444-555555555555");

        outbox.enqueue(UploadQueues.VALIDATION_REQUESTS, new UploadValidationRequest(id, "originals/x.wav"));

        ArgumentCaptor<OutboxMessage> saved = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(repository).save(saved.capture());
        OutboxMessage message = saved.getValue();
        assertThat(message.getDestination()).isEqualTo(UploadQueues.VALIDATION_REQUESTS);
        assertThat(message.getPayloadType()).isEqualTo(UploadValidationRequest.class.getName());
        assertThat(message.getPayload())
                .contains("\"uploadId\":\"11111111-2222-3333-4444-555555555555\"")
                .contains("\"objectKey\":\"originals/x.wav\"");
        assertThat(message.getCreatedAt()).isNotNull();
        assertThat(message.getPublishedAt()).isNull();
    }

}
