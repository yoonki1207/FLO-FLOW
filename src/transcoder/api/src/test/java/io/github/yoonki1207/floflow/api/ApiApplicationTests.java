package io.github.yoonki1207.floflow.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.OutboxMessage;
import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import io.github.yoonki1207.floflow.api.repository.OutboxMessageRepository;
import io.github.yoonki1207.floflow.api.repository.TranscodeJobRepository;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import io.github.yoonki1207.floflow.api.service.OrphanOriginalCleanup;
import io.github.yoonki1207.floflow.api.service.OutboxCleanup;
import io.github.yoonki1207.floflow.api.service.OutboxRelay;
import io.github.yoonki1207.floflow.api.service.OutboxService;
import io.github.yoonki1207.floflow.api.service.PendingUploadTimeout;
import io.github.yoonki1207.floflow.api.service.RejectedOriginalCleanup;
import io.github.yoonki1207.floflow.api.service.TranscodeJobService;
import io.github.yoonki1207.floflow.api.service.UploadService;
import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.TranscodeRequest;
import io.github.yoonki1207.floflow.common.TranscodeResult;
import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import io.github.yoonki1207.floflow.common.UploadValidationResult;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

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

    @Autowired
    OutboxMessageRepository outboxMessageRepository;

    @Autowired
    OutboxRelay outboxRelay;

    @Autowired
    OutboxService outboxService;

    @Autowired
    UploadRepository uploadRepository;

    @Autowired
    TranscodeJobRepository transcodeJobRepository;

    @Autowired
    TranscodeJobService transcodeJobService;

    @Autowired
    UploadService uploadService;

    @Autowired
    PendingUploadTimeout pendingUploadTimeout;

    @Autowired
    RejectedOriginalCleanup rejectedOriginalCleanup;

    @Autowired
    OutboxCleanup outboxCleanup;

    @Autowired
    OrphanOriginalCleanup orphanOriginalCleanup;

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

    @Test
    void queuesATranscodeRequestWhenAnUploadPasses() throws Exception {
        String id = upload("sample.wav");
        UUID uploadId = UUID.fromString(id);

        // Plays the worker passing the file.
        rabbitTemplate.convertAndSend(UploadQueues.VALIDATION_RESULTS, UploadValidationResult.valid(uploadId));

        // The relay publishes the request, so it turns up in the queue the transcode-worker reads.
        TranscodeRequest request = awaitTranscodeRequestFor(uploadId);
        assertThat(request.originalKey()).isEqualTo("originals/" + id + ".wav");
        assertThat(request.outputPrefix()).isEqualTo("hls/" + id + "/" + request.jobId() + "/");
        TranscodeJob job = transcodeJobRepository.findById(request.jobId()).orElseThrow();
        assertThat(job.getUploadId()).isEqualTo(uploadId);
        assertThat(job.getStatus()).isEqualTo(TranscodeJobStatus.QUEUED);
    }

    @Test
    void showsAFinishedTranscodeInTheUpload() throws Exception {
        String id = upload("sample.wav");
        TranscodeRequest request = passAndAwaitTranscodeRequest(id);
        mockMvc.perform(get("/api/v1/uploads/" + id))
                .andExpect(jsonPath("$.transcode.id").value(request.jobId().toString()))
                .andExpect(jsonPath("$.transcode.status").value("QUEUED"));

        // Plays the transcode-worker reporting that every file is stored.
        String masterPlaylistKey = request.outputPrefix() + "master.m3u8";
        rabbitTemplate.convertAndSend(TranscodeQueues.RESULTS, new TranscodeResult(request.jobId(), masterPlaylistKey));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mockMvc.perform(get("/api/v1/uploads/" + id))
                        .andExpect(jsonPath("$.transcode.status").value("SUCCEEDED"))
                        .andExpect(jsonPath("$.transcode.masterPlaylistKey").value(masterPlaylistKey)));
        // The list reads the jobs of all uploads in one query, and shows the same.
        mockMvc.perform(get("/api/v1/uploads"))
                .andExpect(jsonPath("$[?(@.id == '%s')].transcode.status", id).value(contains("SUCCEEDED")));
    }

    @Test
    void marksATranscodeJobFailedWhenItsRequestIsDeadLettered() throws Exception {
        String id = upload("sample.wav");
        TranscodeRequest request = passAndAwaitTranscodeRequest(id);

        // Plays RabbitMQ moving a request the transcode-worker gave up on into the dead-letter queue.
        rabbitTemplate.convertAndSend(TranscodeQueues.REQUESTS_DLQ, request);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mockMvc.perform(get("/api/v1/uploads/" + id))
                        .andExpect(jsonPath("$.transcode.status").value("FAILED"))
                        .andExpect(jsonPath("$.transcode.masterPlaylistKey").isEmpty()));
    }

    @Test
    void failsATranscodeJobOnlyWhileItIsQueued() {
        // Saved straight to the database, then the listeners' calls are made directly, so the
        // test knows when they have finished.
        Upload upload = uploadRepository.save(new Upload(UUID.randomUUID(), "a.wav", AudioFormat.WAV, 10, Instant.now()));
        TranscodeJob queued = transcodeJobRepository.save(new TranscodeJob(UUID.randomUUID(), upload.getId(), Instant.now()));
        TranscodeJob succeeded = new TranscodeJob(UUID.randomUUID(), upload.getId(), Instant.now());
        succeeded.succeed("hls/u/s/master.m3u8");
        transcodeJobRepository.save(succeeded);

        transcodeJobService.markFailed(queued.getId());
        transcodeJobService.markFailed(succeeded.getId());
        transcodeJobService.markFailed(UUID.randomUUID());

        assertThat(transcodeJobRepository.findById(queued.getId()).orElseThrow().getStatus())
                .isEqualTo(TranscodeJobStatus.FAILED);
        TranscodeJob succeededNow = transcodeJobRepository.findById(succeeded.getId()).orElseThrow();
        assertThat(succeededNow.getStatus()).isEqualTo(TranscodeJobStatus.SUCCEEDED);
        assertThat(succeededNow.getMasterPlaylistKey()).isEqualTo("hls/u/s/master.m3u8");

        // Another delivery of the failed job's request stored every file after all.
        transcodeJobService.applyResult(new TranscodeResult(queued.getId(), "hls/u/q/master.m3u8"));

        TranscodeJob queuedNow = transcodeJobRepository.findById(queued.getId()).orElseThrow();
        assertThat(queuedNow.getStatus()).isEqualTo(TranscodeJobStatus.SUCCEEDED);
        assertThat(queuedNow.getMasterPlaylistKey()).isEqualTo("hls/u/q/master.m3u8");
    }

    @Test
    void findsNoTranscodeJobsForNoUploads() {
        // The list asks this when there are no uploads yet.
        assertThat(transcodeJobRepository.findByUploadIdIn(List.of())).isEmpty();
    }

    @Test
    void marksAnUploadFailedWhenItsRequestIsDeadLettered() throws Exception {
        String id = upload("sample.wav");

        // Plays RabbitMQ moving a request the worker gave up on into the dead-letter queue.
        rabbitTemplate.convertAndSend(UploadQueues.VALIDATION_REQUESTS_DLQ,
                new UploadValidationRequest(UUID.fromString(id), "originals/" + id + ".wav"));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mockMvc.perform(get("/api/v1/uploads/" + id))
                        .andExpect(jsonPath("$.status").value("FAILED"))
                        .andExpect(jsonPath("$.failureReason").value("The server could not finish checking the file.")));
    }

    @Test
    void leavesAnUploadThatHasAVerdictAloneWhenItsRequestIsDeadLettered() {
        // Saved straight to the database, then the listener's call is made directly, so the test
        // knows when it has finished.
        Upload ready = new Upload(UUID.randomUUID(), "ready.wav", AudioFormat.WAV, 10, Instant.now());
        ready.markReady();
        uploadRepository.save(ready);
        Upload rejected = new Upload(UUID.randomUUID(), "rejected.wav", AudioFormat.WAV, 10, Instant.now());
        rejected.reject("Not PCM.");
        uploadRepository.save(rejected);

        uploadService.markValidationFailed(ready.getId());
        uploadService.markValidationFailed(rejected.getId());
        uploadService.markValidationFailed(UUID.randomUUID());

        assertThat(uploadRepository.findById(ready.getId()).orElseThrow().getStatus()).isEqualTo(UploadStatus.READY);
        Upload rejectedNow = uploadRepository.findById(rejected.getId()).orElseThrow();
        assertThat(rejectedNow.getStatus()).isEqualTo(UploadStatus.REJECTED);
        assertThat(rejectedNow.getFailureReason()).isEqualTo("Not PCM.");
    }

    @Test
    void startsOneTranscodeJobPerUploadWhateverOrderItsVerdictsArriveIn() {
        // Each upload is checked three times. The verdicts are applied directly, in a fixed order.
        Upload rejectedFirst = uploadRepository.save(new Upload(UUID.randomUUID(), "a.wav", AudioFormat.WAV, 10, Instant.now()));
        Upload passedFirst = uploadRepository.save(new Upload(UUID.randomUUID(), "b.wav", AudioFormat.WAV, 10, Instant.now()));

        uploadService.applyValidationResult(UploadValidationResult.invalid(rejectedFirst.getId(), "The file could not be read as audio."));
        uploadService.applyValidationResult(UploadValidationResult.valid(rejectedFirst.getId()));
        uploadService.applyValidationResult(UploadValidationResult.invalid(rejectedFirst.getId(), "The file could not be read as audio."));

        uploadService.applyValidationResult(UploadValidationResult.valid(passedFirst.getId()));
        uploadService.applyValidationResult(UploadValidationResult.invalid(passedFirst.getId(), "The file could not be read as audio."));
        uploadService.applyValidationResult(UploadValidationResult.valid(passedFirst.getId()));

        for (Upload upload : new Upload[] {rejectedFirst, passedFirst}) {
            assertThat(uploadRepository.findById(upload.getId()).orElseThrow().getStatus()).isEqualTo(UploadStatus.READY);
            assertThat(transcodeJobRepository.findAll()).filteredOn(job -> job.getUploadId().equals(upload.getId())).hasSize(1);
        }
    }

    @Test
    void keepsAVerdictItCannotReadInTheDeadLetterQueue() {
        Message unreadable = MessageBuilder.withBody("this is not JSON".getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .build();

        rabbitTemplate.send(UploadQueues.VALIDATION_RESULTS, unreadable);

        // The api retries for about 31 seconds, gives up, and rejects it; RabbitMQ then moves it
        // to the dead-letter queue.
        Message deadLettered = rabbitTemplate.receive(UploadQueues.VALIDATION_RESULTS_DLQ, 60_000);
        assertThat(deadLettered).isNotNull();
        assertThat(new String(deadLettered.getBody(), StandardCharsets.UTF_8)).isEqualTo("this is not JSON");
    }

    @Test
    void marksTheOutboxMessagePublishedOnceTheBrokerConfirms() throws Exception {
        String id = upload("sample.wav");

        // The relay runs on its own timer, so keep checking until it has sent this upload's message.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(outboxMessageFor(id).getPublishedAt()).isNotNull());
    }

    @Test
    void keepsAnOutboxMessageNoQueueAccepts() {
        OutboxMessage stray = outboxMessageRepository.save(new OutboxMessage(
                "no.such.queue", UploadValidationRequest.class.getName(), "{}", Instant.now()));
        try {
            outboxRelay.relayPending();

            assertThat(outboxMessageRepository.findById(stray.getId()).orElseThrow().getPublishedAt()).isNull();
        } finally {
            // Otherwise the relay keeps retrying it for the rest of the test run.
            outboxMessageRepository.delete(stray);
        }
    }

    @Test
    void refusesToWriteToTheOutboxOutsideATransaction() {
        assertThatThrownBy(() -> outboxService.enqueue(UploadQueues.VALIDATION_REQUESTS,
                new UploadValidationRequest(UUID.randomUUID(), "originals/x.wav")))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void failsOnlyUploadsStillPendingAfterTheDeadline() {
        // Saved straight to the database, because only there can an upload be made an hour old.
        Instant anHourAgo = Instant.now().minus(Duration.ofHours(1));
        Upload overdue = uploadRepository.save(new Upload(UUID.randomUUID(), "overdue.wav", AudioFormat.WAV, 10, anHourAgo));
        Upload recent = uploadRepository.save(new Upload(UUID.randomUUID(), "recent.wav", AudioFormat.WAV, 10, Instant.now()));
        Upload decided = new Upload(UUID.randomUUID(), "decided.wav", AudioFormat.WAV, 10, anHourAgo);
        decided.markReady();
        uploadRepository.save(decided);

        // The timer may run this too, at any moment; the outcome is the same either way.
        pendingUploadTimeout.failOverdueUploads();

        Upload overdueNow = uploadRepository.findById(overdue.getId()).orElseThrow();
        assertThat(overdueNow.getStatus()).isEqualTo(UploadStatus.FAILED);
        assertThat(overdueNow.getFailureReason()).isEqualTo("The server did not finish checking the file in time.");
        assertThat(uploadRepository.findById(recent.getId()).orElseThrow().getStatus()).isEqualTo(UploadStatus.PENDING);
        assertThat(uploadRepository.findById(decided.getId()).orElseThrow().getStatus()).isEqualTo(UploadStatus.READY);
    }

    @Test
    void asksTheWorkerAgainAboutAnUploadStillPendingAfterItsLastRequest() {
        // Saved straight to the database, so no request was ever sent for these. That plays an
        // upload whose request or verdict was lost, and only there can it be made minutes old.
        Instant elevenMinutesAgo = Instant.now().minus(Duration.ofMinutes(11));
        Upload waiting = uploadRepository.save(new Upload(UUID.randomUUID(), "waiting.wav", AudioFormat.WAV, 10, elevenMinutesAgo));
        Upload recent = uploadRepository.save(new Upload(UUID.randomUUID(), "recent.wav", AudioFormat.WAV, 10, Instant.now()));
        Upload decided = new Upload(UUID.randomUUID(), "decided.wav", AudioFormat.WAV, 10, elevenMinutesAgo);
        decided.markReady();
        uploadRepository.save(decided);

        // The timer may run this too, at any moment; the outcome is the same either way.
        pendingUploadTimeout.requestValidationAgain();

        // The relay publishes the new request, so it turns up in the queue the worker reads.
        UploadValidationRequest request = awaitRequestFor(waiting.getId());
        assertThat(request.objectKey()).isEqualTo("originals/" + waiting.getId() + ".wav");
        Upload waitingNow = uploadRepository.findById(waiting.getId()).orElseThrow();
        assertThat(waitingNow.getStatus()).isEqualTo(UploadStatus.PENDING);
        assertThat(waitingNow.getValidationRequestedAt()).isAfter(elevenMinutesAgo.plus(Duration.ofMinutes(10)));
        assertThat(outboxMessageRepository.findAll()).noneMatch(message ->
                message.getPayload().contains(recent.getId().toString())
                        || message.getPayload().contains(decided.getId().toString()));
    }

    @Test
    void deletesOnlyOriginalsOfRejectedUploadsPastTheirRetention() {
        Instant overAYearAgo = Instant.now().minus(Duration.ofDays(366));
        Upload expired = storedUpload(overAYearAgo, upload -> upload.reject("Not PCM."));
        Upload recent = storedUpload(Instant.now().minus(Duration.ofDays(364)), upload -> upload.reject("Not PCM."));
        Upload ready = storedUpload(overAYearAgo, Upload::markReady);

        // The timer may run this too, at any moment; the outcome is the same either way.
        rejectedOriginalCleanup.deleteExpiredOriginals();

        assertThat(originalExists(expired)).isFalse();
        assertThat(uploadRepository.findById(expired.getId()).orElseThrow().getOriginalDeletedAt()).isNotNull();
        assertThat(originalExists(recent)).isTrue();
        assertThat(originalExists(ready)).isTrue();
        assertThat(uploadRepository.findById(ready.getId()).orElseThrow().getOriginalDeletedAt()).isNull();
    }

    @Test
    void deletesOnlyOutboxMessagesPublishedLongAgo() {
        OutboxMessage old = outboxMessageRepository.save(outboxMessagePublished(Duration.ofDays(8)));
        OutboxMessage recent = outboxMessageRepository.save(outboxMessagePublished(Duration.ofDays(6)));
        // A month old but never sent. Its queue does not exist, so the relay cannot send it during the test.
        OutboxMessage unsent = outboxMessageRepository.save(new OutboxMessage(
                "no.such.queue", UploadValidationRequest.class.getName(), "{}", Instant.now().minus(Duration.ofDays(30))));
        try {
            outboxCleanup.deleteOldPublishedMessages();

            assertThat(outboxMessageRepository.existsById(old.getId())).isFalse();
            assertThat(outboxMessageRepository.existsById(recent.getId())).isTrue();
            assertThat(outboxMessageRepository.existsById(unsent.getId())).isTrue();
        } finally {
            // Otherwise the relay keeps retrying it for the rest of the test run.
            outboxMessageRepository.delete(unsent);
        }
    }

    private static OutboxMessage outboxMessagePublished(Duration ago) {
        Instant publishedAt = Instant.now().minus(ago);
        OutboxMessage message = new OutboxMessage(
                UploadQueues.VALIDATION_REQUESTS, UploadValidationRequest.class.getName(), "{}", publishedAt);
        message.markPublished(publishedAt);
        return message;
    }

    @Test
    void deletesOnlyStoredOriginalsNoUploadRefersTo() {
        // S3 sets a file's time when it is stored, so the test moves the cutoff instead of the file.
        String orphan = "originals/" + UUID.randomUUID() + ".wav";
        putObject(orphan);
        Upload owned = storedUpload(Instant.now(), upload -> { });
        String unknown = "originals/not-an-upload.wav";
        putObject(unknown);
        try {
            // Within the grace period, the orphan might still be an upload whose row is on its way.
            orphanOriginalCleanup.deleteOrphansStoredBefore(Instant.now().minus(Duration.ofMinutes(1)));
            assertThat(objectExists(orphan)).isTrue();

            orphanOriginalCleanup.deleteOrphansStoredBefore(Instant.now().plus(Duration.ofMinutes(1)));
            assertThat(objectExists(orphan)).isFalse();
            assertThat(originalExists(owned)).isTrue();
            assertThat(objectExists(unknown)).isTrue();
        } finally {
            s3Client.deleteObject(request -> request.bucket(s3Properties.bucket()).key(unknown));
        }
    }

    /** Stores an original and saves its row straight to the database, with the given age and status. */
    private Upload storedUpload(Instant createdAt, Consumer<Upload> setStatus) {
        Upload upload = new Upload(UUID.randomUUID(), "sample.wav", AudioFormat.WAV, WAV.length, createdAt);
        setStatus.accept(upload);
        putObject(originalKey(upload));
        return uploadRepository.save(upload);
    }

    private void putObject(String key) {
        s3Client.putObject(request -> request.bucket(s3Properties.bucket()).key(key), RequestBody.fromBytes(WAV));
    }

    private boolean originalExists(Upload upload) {
        return objectExists(originalKey(upload));
    }

    private boolean objectExists(String key) {
        try {
            s3Client.headObject(request -> request.bucket(s3Properties.bucket()).key(key));
            return true;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }

    private static String originalKey(Upload upload) {
        return "originals/" + upload.getId() + ".wav";
    }

    private OutboxMessage outboxMessageFor(String uploadId) {
        return outboxMessageRepository.findAll().stream()
                .filter(message -> message.getPayload().contains(uploadId))
                .findFirst()
                .orElseThrow();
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

    /** Plays the worker passing the upload, and returns the transcode request the api then sends. */
    private TranscodeRequest passAndAwaitTranscodeRequest(String id) {
        UUID uploadId = UUID.fromString(id);
        rabbitTemplate.convertAndSend(UploadQueues.VALIDATION_RESULTS, UploadValidationResult.valid(uploadId));
        return awaitTranscodeRequestFor(uploadId);
    }

    /** Reads transcode requests until the one for this upload turns up. Other tests pass uploads too. */
    private TranscodeRequest awaitTranscodeRequestFor(UUID uploadId) {
        for (int attempt = 0; attempt < 20; attempt++) {
            TranscodeRequest request = rabbitTemplate.receiveAndConvert(
                    TranscodeQueues.REQUESTS, 5_000, new ParameterizedTypeReference<>() {});
            if (request == null) {
                break;
            }
            if (request.uploadId().equals(uploadId)) {
                return request;
            }
        }
        return fail("No transcode request was sent for upload " + uploadId);
    }

}
