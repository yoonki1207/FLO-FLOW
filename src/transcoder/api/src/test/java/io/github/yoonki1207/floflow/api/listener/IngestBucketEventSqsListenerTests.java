package io.github.yoonki1207.floflow.api.listener;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.yoonki1207.floflow.api.service.IngestBatchService;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import tools.jackson.databind.json.JsonMapper;

class IngestBucketEventSqsListenerTests {

    private static final String QUEUE_URL = "https://sqs.ap-northeast-2.amazonaws.com/111122223333/ingest-events";

    // Stand-ins that record calls instead of talking to SQS and the database.
    private final SqsClient sqsClient = mock(SqsClient.class);
    private final IngestBatchService ingestBatchService = mock(IngestBatchService.class);
    private final IngestBucketEventSqsListener listener = new IngestBucketEventSqsListener(
            sqsClient, QUEUE_URL, JsonMapper.builder().build(), ingestBatchService);

    @Test
    void handsTheSignalFileToTheIngestAndDeletesTheMessage() {
        listener.handle(message("""
                {"Records": [{"s3": {"bucket": {"name": "ingest-test"},
                                     "object": {"key": "dist/batch/BatchComplete.json"}}}]}
                """));

        verify(ingestBatchService).onSignal("ingest-test/dist/batch/BatchComplete.json");
        verify(sqsClient).deleteMessage(deleteOfTheMessage());
    }

    @Test
    void deletesTheTestMessageWithoutDoingAnything() {
        listener.handle(message("""
                {"Service": "Amazon S3", "Event": "s3:TestEvent", "Bucket": "ingest-test"}
                """));

        verifyNoInteractions(ingestBatchService);
        verify(sqsClient).deleteMessage(deleteOfTheMessage());
    }

    @Test
    void leavesTheMessageInTheQueueWhenTheIngestFails() {
        // For example while the database is down. SQS hands the message out again later.
        doThrow(new IllegalStateException("database down")).when(ingestBatchService).onSignal(any());

        listener.handle(message("""
                {"Records": [{"s3": {"bucket": {"name": "ingest-test"},
                                     "object": {"key": "dist/batch/BatchComplete.json"}}}]}
                """));

        verify(sqsClient, never()).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    void leavesAMessageItCannotReadInTheQueue() {
        // After the queue's maximum number of receives SQS moves it to the dead-letter queue.
        listener.handle(message("not json"));

        verifyNoInteractions(ingestBatchService);
        verify(sqsClient, never()).deleteMessage(any(DeleteMessageRequest.class));
    }

    private static Message message(String body) {
        return Message.builder().messageId("m1").receiptHandle("handle-1").body(body).build();
    }

    private static DeleteMessageRequest deleteOfTheMessage() {
        return argThat(request -> request.queueUrl().equals(QUEUE_URL) && request.receiptHandle().equals("handle-1"));
    }

}
