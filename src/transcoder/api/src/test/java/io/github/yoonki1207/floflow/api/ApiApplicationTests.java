package io.github.yoonki1207.floflow.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import io.github.yoonki1207.floflow.api.config.IngestProperties;
import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.CreditRole;
import io.github.yoonki1207.floflow.api.domain.Distributor;
import io.github.yoonki1207.floflow.api.domain.IngestBatch;
import io.github.yoonki1207.floflow.api.domain.IngestBatchRelease;
import io.github.yoonki1207.floflow.api.domain.OutboxMessage;
import io.github.yoonki1207.floflow.api.domain.Release;
import io.github.yoonki1207.floflow.api.domain.ReleaseCover;
import io.github.yoonki1207.floflow.api.domain.Track;
import io.github.yoonki1207.floflow.api.domain.TrackCredit;
import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import io.github.yoonki1207.floflow.api.repository.DistributorRepository;
import io.github.yoonki1207.floflow.api.repository.IngestBatchReleaseRepository;
import io.github.yoonki1207.floflow.api.repository.IngestBatchRepository;
import io.github.yoonki1207.floflow.api.repository.OutboxMessageRepository;
import io.github.yoonki1207.floflow.api.repository.ReleaseCoverRepository;
import io.github.yoonki1207.floflow.api.repository.ReleaseRepository;
import io.github.yoonki1207.floflow.api.repository.TrackCreditRepository;
import io.github.yoonki1207.floflow.api.repository.TrackRepository;
import io.github.yoonki1207.floflow.api.repository.TranscodeJobRepository;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import io.github.yoonki1207.floflow.api.service.CoverService;
import io.github.yoonki1207.floflow.api.service.IngestBucket;
import io.github.yoonki1207.floflow.api.service.OrphanOriginalCleanup;
import io.github.yoonki1207.floflow.api.service.OutboxCleanup;
import io.github.yoonki1207.floflow.api.service.OutboxRelay;
import io.github.yoonki1207.floflow.api.service.OutboxService;
import io.github.yoonki1207.floflow.api.service.PendingUploadTimeout;
import io.github.yoonki1207.floflow.api.service.RejectedOriginalCleanup;
import io.github.yoonki1207.floflow.api.service.ReleaseService;
import io.github.yoonki1207.floflow.api.service.TranscodeJobService;
import io.github.yoonki1207.floflow.api.service.UploadService;
import io.github.yoonki1207.floflow.common.CoverQueues;
import io.github.yoonki1207.floflow.common.CoverRequest;
import io.github.yoonki1207.floflow.common.CoverResult;
import io.github.yoonki1207.floflow.common.IngestQueues;
import io.github.yoonki1207.floflow.common.IngestReleaseRequest;
import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.TranscodeRequest;
import io.github.yoonki1207.floflow.common.TranscodeResult;
import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import io.github.yoonki1207.floflow.common.UploadValidationResult;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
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
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ExpirationStatus;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Runs the whole app against real MySQL, RabbitMQ, and MinIO containers. No worker runs here,
 * so where a worker is needed the test plays its part.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "cover.pending.check-delay-ms=1000")
@AutoConfigureMockMvc
class ApiApplicationTests {

    private static final byte[] WAV = "RIFF____WAVEfmt and some audio bytes".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] FLAC = "fLaC and some audio bytes".getBytes(StandardCharsets.US_ASCII);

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
    CoverService covers;

    @Autowired
    ReleaseCoverRepository coverRepository;

    @Autowired
    OrphanOriginalCleanup orphanOriginalCleanup;

    @Autowired
    DistributorRepository distributorRepository;

    @Autowired
    ReleaseRepository releaseRepository;

    @Autowired
    TrackRepository trackRepository;

    @Autowired
    TrackCreditRepository trackCreditRepository;

    @Autowired
    ReleaseService releaseService;

    @Autowired
    IngestProperties ingestProperties;

    @Autowired
    IngestBucket ingestBucket;

    @Autowired
    IngestBatchRepository ingestBatchRepository;

    @Autowired
    IngestBatchReleaseRepository ingestBatchReleaseRepository;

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
                .andExpect(jsonPath("$.playable").value(false))
                .andExpect(jsonPath("$.transcode.status").value("QUEUED"));

        // Plays the transcode-worker reporting that every file is stored.
        String masterPlaylistKey = request.outputPrefix() + "master.m3u8";
        rabbitTemplate.convertAndSend(TranscodeQueues.RESULTS, new TranscodeResult(request.jobId(), masterPlaylistKey));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mockMvc.perform(get("/api/v1/uploads/" + id))
                        .andExpect(jsonPath("$.transcode.status").value("SUCCEEDED"))
                        .andExpect(jsonPath("$.transcode.masterPlaylistKey").value(masterPlaylistKey)));
        assertUploadPlayable(id, true);
        // The list reads the jobs of all uploads in one query, and shows the same.
        mockMvc.perform(get("/api/v1/uploads"))
                .andExpect(jsonPath("$[?(@.id == '%s')].transcode.status", id).value(contains("SUCCEEDED")));
    }

    @Test
    void servesTheMasterPlaylistOfATranscodedUpload() throws Exception {
        Upload upload = storedUpload(Instant.now(), Upload::markReady);
        String prefix = finishTranscode(upload.getId());
        String master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=140800\n128k/index.m3u8\n";
        putHlsFile(prefix + "master.m3u8", "application/vnd.apple.mpegurl", RequestBody.fromString(master));

        mockMvc.perform(get("/api/v1/uploads/{id}/playback/master.m3u8", upload.getId()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentType("application/vnd.apple.mpegurl"))
                .andExpect(content().string(master));
    }

    @Test
    void servesThePlaylistInitFileAndAudioSegmentsAtTheirRelativeUrls() throws Exception {
        UUID id = storedUpload(Instant.now(), Upload::markReady).getId();
        String prefix = finishTranscode(id) + "128k/";
        String url = "/api/v1/uploads/" + id + "/playback/128k/";
        String playlist = "#EXTM3U\n#EXT-X-MAP:URI=\"init_1.mp4\"\n#EXTINF:6,\nsegment_000.m4s\n#EXT-X-ENDLIST\n";
        byte[] init = {0, 1, 2};
        byte[] segment = {3, 4, 5, 6};
        putHlsFile(prefix + "index.m3u8", "application/vnd.apple.mpegurl", RequestBody.fromString(playlist));
        putHlsFile(prefix + "init_1.mp4", "audio/mp4", RequestBody.fromBytes(init));
        putHlsFile(prefix + "segment_000.m4s", "audio/mp4", RequestBody.fromBytes(segment));

        mockMvc.perform(get(url + "index.m3u8"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/vnd.apple.mpegurl"))
                .andExpect(content().string(playlist));
        mockMvc.perform(get(url + "init_1.mp4"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("audio/mp4"))
                .andExpect(content().bytes(init));
        mockMvc.perform(get(url + "segment_000.m4s"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("audio/mp4"))
                .andExpect(content().bytes(segment));
        mockMvc.perform(get(url + "segment_000.m4s").header("Range", "bytes=1-2"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 1-2/4"))
                .andExpect(content().bytes(new byte[] {4, 5}));

        mockMvc.perform(get(url + "segment_001.m4s")).andExpect(status().isNotFound());
        // Even an existing object under the same prefix cannot be requested by an arbitrary name.
        putObject(prefix + "original.wav");
        mockMvc.perform(get(url + "original.wav")).andExpect(status().isNotFound());
    }

    @Test
    void playbackRequiresAnUploadWhoseNewestJobSucceeded() throws Exception {
        String url = "/api/v1/uploads/{id}/playback/master.m3u8";
        mockMvc.perform(get(url, UUID.randomUUID())).andExpect(status().isNotFound());
        mockMvc.perform(get(url, upload("pending.wav"))).andExpect(status().isConflict());

        UUID id = storedUpload(Instant.now(), Upload::markReady).getId();
        finishTranscode(id);
        TranscodeJob newer = new TranscodeJob(UUID.randomUUID(), id, Instant.now());
        transcodeJobRepository.save(newer);
        mockMvc.perform(get(url, id)).andExpect(status().isConflict());
        assertUploadPlayable(id.toString(), false);
        transcodeJobService.markFailed(newer.getId());
        mockMvc.perform(get(url, id)).andExpect(status().isConflict());
        assertUploadPlayable(id.toString(), false);
    }

    @Test
    void checksTheDistributorsContractEvenForADirectSegmentRequest() throws Exception {
        String distributorId = registerDistributor();
        String body = deliver(distributorId, "A-1001").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.tracks[0].upload.id");
        TranscodeRequest request = passAndAwaitTranscodeRequest(id);
        String segment = "64k/segment_000.m4s";
        putHlsFile(request.outputPrefix() + segment, "audio/mp4", RequestBody.fromBytes(new byte[] {1, 2}));
        transcodeJobService.applyResult(new TranscodeResult(request.jobId(), request.outputPrefix() + "master.m3u8"));
        String url = "/api/v1/uploads/" + id + "/playback/";
        mockMvc.perform(get(url + segment)).andExpect(status().isOk());
        assertUploadPlayable(id, true);

        // End the contract between two requests, without waiting for a timer.
        Distributor distributor = distributorRepository.findById(UUID.fromString(distributorId)).orElseThrow();
        distributorRepository.save(new Distributor(distributor.getId(), distributor.getName(),
                distributor.getContractStartsAt(), Instant.now(), distributor.getCreatedAt()));
        mockMvc.perform(get(url + "master.m3u8")).andExpect(status().isForbidden());
        mockMvc.perform(get(url + segment)).andExpect(status().isForbidden());
        assertUploadPlayable(id, false);
    }

    private void assertUploadPlayable(String id, boolean playable) throws Exception {
        mockMvc.perform(get("/api/v1/uploads/" + id))
                .andExpect(jsonPath("$.playable").value(playable));
        mockMvc.perform(get("/api/v1/uploads"))
                .andExpect(jsonPath("$[?(@.id == '%s')].playable", id).value(contains(playable)));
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

    @Test
    void acceptsAnOptionalCoverSeparatelyFromTheTracks() throws Exception {
        String releaseId = deliverWithCover();
        String releasePath = "/api/v1/releases/" + releaseId;
        String image = releasePath + "/cover?size=";
        mockMvc.perform(get(image + 150)).andExpect(status().isNotFound());
        mockMvc.perform(get(image + 800)).andExpect(status().isBadRequest());

        CoverRequest request = awaitCoverRequest(releaseId);
        assertThat(request.originalKey()).isEqualTo("covers/originals/" + request.coverId() + ".jpg");
        assertThat(outboxMessageFor(request.coverId().toString()).getDestination()).isEqualTo(CoverQueues.REQUESTS);
        // Simulate the worker writing both objects before reporting success.
        for (int size : List.of(150, 500)) {
            s3Client.putObject(put -> put.bucket(s3Properties.bucket()).key(CoverRequest.processedKey(request.coverId(), size)),
                    RequestBody.fromString("WebP-" + size));
        }
        CoverResult result = new CoverResult(request.coverId(), CoverResult.Status.SUCCEEDED, 768, 768, null);
        rabbitTemplate.convertAndSend(CoverQueues.RESULTS, result);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mockMvc.perform(get(releasePath))
                        .andExpect(jsonPath("$.cover.status").value("SUCCEEDED"))
                        .andExpect(jsonPath("$.cover.originalWidth").value(768))
                        .andExpect(jsonPath("$.cover.originalHeight").value(768))
                        .andExpect(jsonPath("$.cover.thumbnailUrl").value(image + 150))
                        .andExpect(jsonPath("$.cover.mediumUrl").value(image + 500))
                        .andExpect(jsonPath("$.cover.originalKey").doesNotExist()));

        // Duplicate and late reports cannot undo a completed cover.
        covers.applyResult(result);
        covers.markFailed(request.coverId());
        for (int size : List.of(150, 500)) {
            mockMvc.perform(get(image + size))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType("image/webp"))
                    .andExpect(content().bytes(("WebP-" + size).getBytes(StandardCharsets.UTF_8)));
        }

        // Uncommitted originals are eventually removed, but neither owned files nor WebPs are touched.
        String orphan = "covers/originals/" + UUID.randomUUID() + ".png";
        putObject(orphan);
        orphanOriginalCleanup.deleteOrphansStoredBefore(Instant.now().minusSeconds(60));
        assertThat(objectExists(orphan)).isTrue();
        orphanOriginalCleanup.deleteOrphansStoredBefore(Instant.now().plusSeconds(60));
        assertThat(objectExists(orphan)).isFalse();
        assertThat(objectExists(request.originalKey())).isTrue();
        assertThat(objectExists(CoverRequest.processedKey(request.coverId(), 500))).isTrue();
    }

    @Test
    void stopsWaitingForMissingCoverResultsAfterTheDeadline() throws Exception {
        String body = deliver(registerDistributor(), "LOST").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        UUID releaseId = UUID.fromString(JsonPath.read(body, "$.id"));
        UUID coverId = UUID.randomUUID();
        coverRepository.save(new ReleaseCover(coverId, releaseId, "cover.png",
                "covers/originals/" + coverId + ".png", Instant.now().minus(Duration.ofMinutes(31))));

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                mockMvc.perform(get("/api/v1/releases/" + releaseId))
                        .andExpect(jsonPath("$.cover.status").value("FAILED"))
                        .andExpect(jsonPath("$.cover.failureReason").value("Cover processing timed out."))
                        .andExpect(jsonPath("$.tracks[*].upload.status", contains("PENDING", "PENDING"))));
    }

    @Test
    void failsOnlyTheCoverWhenTheWorkerExhaustsItsRetries() throws Exception {
        String id = deliverWithCover();
        CoverRequest request = awaitCoverRequest(id);
        // The worker wrote the thumbnail but could not finish the second upload.
        String partial = CoverRequest.processedKey(request.coverId(), CoverRequest.THUMBNAIL_SIZE);
        putObject(partial);
        orphanOriginalCleanup.deleteOrphansStoredBefore(Instant.now().plusSeconds(60));
        assertThat(objectExists(partial)).isTrue();
        rabbitTemplate.convertAndSend(CoverQueues.REQUESTS_DLQ, request);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mockMvc.perform(get("/api/v1/releases/" + id))
                        .andExpect(jsonPath("$.cover.status").value("FAILED"))
                        .andExpect(jsonPath("$.cover.failureReason").isNotEmpty())
                        .andExpect(jsonPath("$.cover.mediumUrl").isEmpty())
                        .andExpect(jsonPath("$.tracks[*].upload.status", contains("PENDING", "PENDING"))));

        orphanOriginalCleanup.deleteOrphansStoredBefore(Instant.now().minusSeconds(60));
        assertThat(objectExists(partial)).isTrue();
        orphanOriginalCleanup.deleteOrphansStoredBefore(Instant.now().plusSeconds(60));
        assertThat(objectExists(partial)).isFalse();
        assertThat(objectExists(request.originalKey())).isTrue();
    }

    @Test
    void storesADeliveredReleaseAndAsksTheWorkerToCheckEachTrack() throws Exception {
        String distributorId = registerDistributor();

        String body = deliver(distributorId, "A-1001").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        UUID releaseId = UUID.fromString(JsonPath.read(body, "$.id"));
        UUID firstUpload = UUID.fromString(JsonPath.read(body, "$.tracks[0].upload.id"));
        UUID secondUpload = UUID.fromString(JsonPath.read(body, "$.tracks[1].upload.id"));

        // One row in releases, with the values as MySQL holds them.
        Release release = releaseRepository.findById(releaseId).orElseThrow();
        assertThat(release.getDistributorId()).isEqualTo(UUID.fromString(distributorId));
        assertThat(release.getDistributorReleaseId()).isEqualTo("A-1001");
        assertThat(release.getUpc()).isEqualTo("8800000000017");
        assertThat(release.getTitle()).isEqualTo("봄날");
        assertThat(release.getPLine()).isEqualTo("℗ 2026 봄레이블");
        assertThat(release.getReleaseDate()).isEqualTo(LocalDate.of(2026, 3, 1));
        // Sent as 18:00 at +09:00.
        assertThat(release.getAvailableFrom()).isEqualTo(Instant.parse("2026-03-01T09:00:00Z"));
        assertThat(release.getAvailableUntil()).isNull();

        // Two rows in tracks, each pointing at its own row in uploads.
        List<Track> tracks = trackRepository.findByReleaseId(releaseId).stream()
                .sorted(Comparator.comparingInt(Track::getTrackNumber))
                .toList();
        assertThat(tracks).extracting(Track::getUploadId).containsExactly(firstUpload, secondUpload);
        assertThat(tracks).extracting(Track::getIsrc).containsExactly("KRA402600001", "KRA402600002");
        assertThat(tracks).extracting(Track::isExplicit).containsExactly(false, true);
        assertThat(tracks).extracting(Track::isTitleTrack).containsExactly(true, false);
        assertThat(uploadRepository.findById(firstUpload).orElseThrow().getOriginalFilename()).isEqualTo("01-bomnal.flac");
        assertThat(uploadRepository.findById(secondUpload).orElseThrow().getStatus()).isEqualTo(UploadStatus.PENDING);

        // Three rows in track_credits, all on the first track.
        assertThat(trackCreditRepository.findByTrackIdIn(List.of(tracks.get(0).getId(), tracks.get(1).getId())))
                .extracting(TrackCredit::getTrackId, TrackCredit::getRole, TrackCredit::getName, TrackCredit::getSortOrder)
                .containsExactlyInAnyOrder(
                        tuple(tracks.get(0).getId(), CreditRole.LYRICIST, "김작사", 1),
                        tuple(tracks.get(0).getId(), CreditRole.LYRICIST, "박작사", 2),
                        tuple(tracks.get(0).getId(), CreditRole.COMPOSER, "이작곡", 1));

        // Each file is stored under its upload's id.
        assertThat(objectExists("originals/" + firstUpload + ".flac")).isTrue();
        assertThat(objectExists("originals/" + secondUpload + ".wav")).isTrue();

        // One request per track to check its file, written with the rows and then published.
        for (UUID uploadId : List.of(firstUpload, secondUpload)) {
            assertThat(outboxMessageFor(uploadId.toString()).getDestination()).isEqualTo(UploadQueues.VALIDATION_REQUESTS);
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(outboxMessageFor(uploadId.toString()).getPublishedAt()).isNotNull());
        }

        // Reading it back gives what was delivered. Nothing is checked yet, so nothing is playable.
        mockMvc.perform(get("/api/v1/releases/" + releaseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cover").isEmpty())
                .andExpect(jsonPath("$.displayTitle").value("봄날"))
                .andExpect(jsonPath("$.validityPeriod.startDateTime").value("2026-03-01T09:00:00Z"))
                .andExpect(jsonPath("$.tracks[0].contributors[*].name").value(contains("김작사", "박작사", "이작곡")))
                .andExpect(jsonPath("$.tracks[*].upload.status").value(contains("PENDING", "PENDING")))
                .andExpect(jsonPath("$.tracks[*].playable").value(contains(false, false)));
    }

    @Test
    void showsOnlyTheTranscodedTrackAsPlayable() throws Exception {
        String body = deliver(registerDistributor(), "A-1001").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String releaseId = JsonPath.read(body, "$.id");
        String firstUpload = JsonPath.read(body, "$.tracks[0].upload.id");

        // Plays the worker passing the first track's file, then the transcode-worker storing its HLS files.
        TranscodeRequest request = passAndAwaitTranscodeRequest(firstUpload);
        rabbitTemplate.convertAndSend(TranscodeQueues.RESULTS,
                new TranscodeResult(request.jobId(), request.outputPrefix() + "master.m3u8"));

        // The second track was never checked, so it stays where it was.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mockMvc.perform(get("/api/v1/releases/" + releaseId))
                        .andExpect(jsonPath("$.tracks[0].upload.status").value("READY"))
                        .andExpect(jsonPath("$.tracks[0].upload.transcode.status").value("SUCCEEDED"))
                        .andExpect(jsonPath("$.tracks[0].upload.playable").value(true))
                        .andExpect(jsonPath("$.tracks[0].playable").value(true))
                        .andExpect(jsonPath("$.tracks[1].upload.status").value("PENDING"))
                        .andExpect(jsonPath("$.tracks[1].playable").value(false)));
    }

    @Test
    void refusesAReleaseTheDistributorAlreadyDelivered() throws Exception {
        String distributorId = registerDistributor();
        deliver(distributorId, "A-1001").andExpect(status().isCreated());
        long releases = releaseRepository.count();
        long tracks = trackRepository.count();
        long uploads = uploadRepository.count();

        deliver(distributorId, "A-1001")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail")
                        .value("This distributor already delivered a release with the distributorReleaseId A-1001."));

        // Other tests add rows of their own, but none runs at the same time as this one.
        assertThat(releaseRepository.count()).isEqualTo(releases);
        assertThat(trackRepository.count()).isEqualTo(tracks);
        assertThat(uploadRepository.count()).isEqualTo(uploads);
        // Another distributor may use the same id for a release of its own.
        deliver(registerDistributor(), "A-1001").andExpect(status().isCreated());
    }

    @Test
    void refusesToRecordAnUploadOutsideATransaction() {
        assertThatThrownBy(() -> uploadService.record(
                new UploadService.StoredOriginal(UUID.randomUUID(), "a.wav", AudioFormat.WAV, 10)))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void refusesToRecordAReleaseOutsideATransaction() {
        // The refusal comes before the method runs, so what is passed does not matter.
        assertThatThrownBy(() -> releaseService.record(UUID.randomUUID(), null, null))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void preparesTheIngestBucketOnStartup() {
        String bucket = ingestProperties.bucket();

        assertThat(s3Client.getBucketLifecycleConfiguration(request -> request.bucket(bucket)).rules())
                .singleElement().satisfies(rule -> {
                    assertThat(rule.status()).isEqualTo(ExpirationStatus.ENABLED);
                    assertThat(rule.expiration().days()).isEqualTo(30);
                });
        assertThat(s3Client.getBucketNotificationConfiguration(request -> request.bucket(bucket))
                .queueConfigurations())
                .singleElement().satisfies(reported -> {
                    assertThat(reported.queueArn()).isEqualTo("arn:minio:sqs::INGEST:amqp");
                    assertThat(reported.eventsAsStrings()).containsExactly("s3:ObjectCreated:*");
                    assertThat(reported.filter().key().filterRules()).singleElement().satisfies(rule -> {
                        assertThat(rule.nameAsString()).isEqualToIgnoringCase("suffix");
                        assertThat(rule.value()).isEqualTo("/BatchComplete.json");
                    });
                });
    }

    @Test
    void refusesToCopyACoverReplacedAfterListing() {
        String folder = UUID.randomUUID() + "/album/resources/";
        String key = folder + "cover.jpg";
        drop(key, new byte[] {1, 2, 3});
        var listed = ingestBucket.files(folder).getFirst();

        drop(key, new byte[] {4, 5, 6});
        assertThatThrownBy(() -> covers.store(listed))
                .isInstanceOfSatisfying(S3Exception.class, e -> assertThat(e.statusCode()).isEqualTo(412));

        // A retry lists the folder again and can copy the replacement.
        var stored = covers.store(ingestBucket.files(folder).getFirst());
        assertThat(s3Client.getObjectAsBytes(get -> get.bucket(s3Properties.bucket()).key(stored.key()))
                .asByteArray()).containsExactly(4, 5, 6);
    }

    @Test
    void rechecksTheSizeWhenAReplacementCoverExceedsTheLimit() {
        String folder = UUID.randomUUID() + "/album/resources/";
        String key = folder + "cover.jpg";
        drop(key, new byte[] {1});
        var listed = ingestBucket.files(folder).getFirst();

        drop(key, new byte[(int) CoverRequest.MAX_BYTES + 1]);
        assertThatThrownBy(() -> covers.store(listed))
                .isInstanceOfSatisfying(S3Exception.class, e -> assertThat(e.statusCode()).isEqualTo(412));

        var replacement = ingestBucket.files(folder).getFirst();
        assertThatThrownBy(() -> covers.store(replacement))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(400);
                    assertThat(e.getReason()).contains("10 MiB");
                });
    }

    @Test
    void refusesToReadAnAudioHeaderReplacedAfterListing() {
        String folder = UUID.randomUUID() + "/album/resources/";
        String key = folder + "01.flac";
        drop(key, FLAC);
        var listed = ingestBucket.files(folder).getFirst();

        drop(key, WAV);
        assertThatThrownBy(() -> uploadService.check(listed))
                .isInstanceOfSatisfying(S3Exception.class, e -> assertThat(e.statusCode()).isEqualTo(412));
    }

    @Test
    void takesInABatchADistributorUploadedToTheIngestBucket() throws Exception {
        String distributorId = registerDistributor();
        String batchId = "batch-" + UUID.randomUUID();
        String batch = distributorId + "/" + batchId + "/";
        byte[] signal = """
                {"releases": ["complete", "one-file-short"]}""".getBytes(StandardCharsets.UTF_8);
        drop(batch + "complete/release.json", withCover("B-2001"));
        drop(batch + "complete/resources/cover.jpg", new byte[] {1, 2, 3});
        drop(batch + "complete/resources/01-bomnal.flac", FLAC);
        drop(batch + "complete/resources/02-bomnal-inst.wav", WAV);
        drop(batch + "one-file-short/release.json", description("B-2002"));
        drop(batch + "one-file-short/resources/01-bomnal.flac", FLAC);
        // The signal file goes last. MinIO reports it to RabbitMQ, and the api takes it from there:
        // nothing in this test calls the api to say that a batch is waiting.
        drop(batch + "BatchComplete.json", signal);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(batchesNamed(batchId)).singleElement().satisfies(listed -> assertThat(listed)
                        .containsEntry("distributorId", distributorId)
                        .containsEntry("status", "DONE")
                        .containsEntry("pending", 0)
                        .containsEntry("accepted", 1)
                        .containsEntry("rejected", 1)
                        .containsEntry("failed", 0)));

        String id = (String) batchesNamed(batchId).get(0).get("id");
        String shown = mockMvc.perform(get("/api/v1/ingest-batches/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.releases[*].folder", contains("complete", "one-file-short")))
                .andExpect(jsonPath("$.releases[0].status").value("ACCEPTED"))
                .andExpect(jsonPath("$.releases[1].status").value("REJECTED"))
                .andExpect(jsonPath("$.releases[1].releaseId").isEmpty())
                .andExpect(jsonPath("$.releases[1].reason").value(
                        "soundRecordings[1].fileName names 02-bomnal-inst.wav, but no file with that name was sent."))
                .andReturn().getResponse().getContentAsString();
        String releaseId = JsonPath.read(shown, "$.releases[0].releaseId");

        // The folder became a release like one delivered over HTTP: rows, PENDING uploads, and
        // a request for the worker to check each file.
        String release = mockMvc.perform(get("/api/v1/releases/" + releaseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.distributorReleaseId").value("B-2001"))
                .andExpect(jsonPath("$.tracks[*].upload.filename", contains("01-bomnal.flac", "02-bomnal-inst.wav")))
                .andExpect(jsonPath("$.tracks[*].upload.status", contains("PENDING", "PENDING")))
                .andReturn().getResponse().getContentAsString();
        String flacUploadId = JsonPath.read(release, "$.tracks[0].upload.id");
        // The original is a copy the storage made in the api's own bucket, byte for byte.
        assertThat(s3Client.getObjectAsBytes(request -> request
                        .bucket(s3Properties.bucket())
                        .key("originals/" + flacUploadId + ".flac"))
                .asByteArray()).isEqualTo(FLAC);
        assertThat(awaitRequestFor(UUID.fromString(flacUploadId)).objectKey())
                .isEqualTo("originals/" + flacUploadId + ".flac");

        CoverRequest art = awaitCoverRequest(releaseId);
        assertThat(s3Client.getObjectAsBytes(request -> request.bucket(s3Properties.bucket()).key(art.originalKey()))
                .asByteArray()).containsExactly(1, 2, 3);
        rabbitTemplate.convertAndSend(CoverQueues.RESULTS,
                new CoverResult(art.coverId(), CoverResult.Status.REJECTED, null, null, "Unreadable image."));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mockMvc.perform(get("/api/v1/releases/" + releaseId))
                        .andExpect(jsonPath("$.cover.status").value("REJECTED"))
                        .andExpect(jsonPath("$.cover.failureReason").value("Unreadable image."))
                        .andExpect(jsonPath("$.cover.thumbnailUrl").isEmpty())
                        .andExpect(jsonPath("$.tracks[*].upload.status", contains("PENDING", "PENDING"))));
        mockMvc.perform(get("/api/v1/releases/" + releaseId + "/cover?size=500")).andExpect(status().isNotFound());

        // The distributor reads the result from a file in the batch's own folder.
        String ack = s3Client.getObjectAsBytes(request -> request
                        .bucket(ingestProperties.bucket())
                        .key(batch + "Ack.json"))
                .asUtf8String();
        assertThat(JsonPath.<String>read(ack, "$.batchId")).isEqualTo(batchId);
        assertThat(JsonPath.<String>read(ack, "$.status")).isEqualTo("DONE");
        assertThat(JsonPath.<List<String>>read(ack, "$.releases[*].status")).containsExactly("ACCEPTED", "REJECTED");

        // The distributor adds the missing file and uploads the signal file again. The folder
        // that was refused is looked at again; the one that was taken in is left as it is.
        drop(batch + "one-file-short/resources/02-bomnal-inst.wav", WAV);
        drop(batch + "BatchComplete.json", signal);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(batchesNamed(batchId)).singleElement().satisfies(listed -> assertThat(listed)
                        .containsEntry("status", "DONE")
                        .containsEntry("accepted", 2)
                        .containsEntry("rejected", 0)));
        mockMvc.perform(get("/api/v1/ingest-batches/" + id))
                .andExpect(jsonPath("$.releases[0].releaseId").value(releaseId))
                .andExpect(jsonPath("$.releases[1].status").value("ACCEPTED"))
                .andExpect(jsonPath("$.releases[1].reason").isEmpty());
    }

    @Test
    void rejectsABatchWhoseSignalFileListsNoReleases() throws Exception {
        String distributorId = registerDistributor();
        String batchId = "batch-" + UUID.randomUUID();
        String batch = distributorId + "/" + batchId + "/";

        drop(batch + "BatchComplete.json", "{\"releases\": []}".getBytes(StandardCharsets.UTF_8));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(batchesNamed(batchId)).singleElement().satisfies(listed -> assertThat(listed)
                        .containsEntry("status", "REJECTED")
                        .containsEntry("reason", "releases must have at least one item.")));
        String ack = s3Client.getObjectAsBytes(request -> request
                        .bucket(ingestProperties.bucket())
                        .key(batch + "Ack.json"))
                .asUtf8String();
        assertThat(JsonPath.<String>read(ack, "$.status")).isEqualTo("REJECTED");
        assertThat(JsonPath.<String>read(ack, "$.reason")).isEqualTo("releases must have at least one item.");
    }

    @Test
    void readsABatchIdWhoseCharactersTheStorageEncodesInItsEvent() throws Exception {
        String distributorId = registerDistributor();
        // The event carries the key URL-encoded: a space as "+", a "+" as "%2B", Korean as bytes.
        String batchId = "batch 1+2 한글-" + UUID.randomUUID();

        drop(distributorId + "/" + batchId + "/BatchComplete.json",
                "{\"releases\": []}".getBytes(StandardCharsets.UTF_8));

        // Under its own name, not under the encoded one.
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(batchesNamed(batchId)).singleElement().satisfies(listed -> assertThat(listed)
                        .containsEntry("status", "REJECTED")));
    }

    @Test
    void failsABatchReleaseWhoseRequestTheApiGaveUpOn() throws Exception {
        UUID distributorId = UUID.fromString(registerDistributor());
        // A batch with one release that waits. Its request is never sent, so nothing takes it in.
        IngestBatch batch = ingestBatchRepository.save(
                new IngestBatch(UUID.randomUUID(), distributorId, "batch-" + UUID.randomUUID(), Instant.now()));
        IngestBatchRelease release = ingestBatchReleaseRepository.save(
                new IngestBatchRelease(UUID.randomUUID(), batch.getId(), "album"));

        // What RabbitMQ does when the listener's retries run out: the request lands in the
        // dead-letter queue.
        rabbitTemplate.convertAndSend(IngestQueues.RELEASE_REQUESTS_DLQ, new IngestReleaseRequest(release.getId()));

        // Nothing waits any more, so the batch is finished as well, with the failure in its result.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mockMvc.perform(get("/api/v1/ingest-batches/" + batch.getId()))
                        .andExpect(jsonPath("$.status").value("DONE"))
                        .andExpect(jsonPath("$.releases[0].status").value("FAILED"))
                        .andExpect(jsonPath("$.releases[0].reason").value("The service could not take this "
                                + "release in. Upload the signal file again to have it tried again.")));
        String ack = s3Client.getObjectAsBytes(request -> request
                        .bucket(ingestProperties.bucket())
                        .key(distributorId + "/" + batch.getBatchId() + "/Ack.json"))
                .asUtf8String();
        assertThat(JsonPath.<List<String>>read(ack, "$.releases[*].status")).containsExactly("FAILED");
    }

    @Test
    void keepsNamesApartThatDifferOnlyByASpaceAtTheEnd() throws Exception {
        UUID distributorId = UUID.fromString(registerDistributor());
        String batchId = "batch-" + UUID.randomUUID();
        // The storage keeps "batch/" and "batch /" as two folders, so they are two batches here,
        // and "album" and "album " are two folders of one batch.
        IngestBatch batch = ingestBatchRepository.save(
                new IngestBatch(UUID.randomUUID(), distributorId, batchId, Instant.now()));
        IngestBatch spaced = ingestBatchRepository.save(
                new IngestBatch(UUID.randomUUID(), distributorId, batchId + " ", Instant.now()));
        ingestBatchReleaseRepository.save(new IngestBatchRelease(UUID.randomUUID(), batch.getId(), "album"));
        ingestBatchReleaseRepository.save(new IngestBatchRelease(UUID.randomUUID(), batch.getId(), "album "));

        assertThat(ingestBatchRepository.findByDistributorIdAndBatchId(distributorId, batchId + " "))
                .hasValueSatisfying(found -> assertThat(found.getId()).isEqualTo(spaced.getId()));
        assertThat(ingestBatchReleaseRepository.findByIngestBatchIdOrderByFolderAsc(batch.getId()))
                .extracting(IngestBatchRelease::getFolder).containsExactly("album", "album ");
    }

    /** Registers a distributor whose contract has no end, under a name no other test uses. */
    private String registerDistributor() throws Exception {
        String body = mockMvc.perform(post("/api/v1/distributors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Distributor %s", "contractStartsAt": "2026-01-01T00:00:00+09:00"}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private static byte[] withCover(String id) {
        return new String(description(id), StandardCharsets.UTF_8)
                .replace("\"soundRecordings\":", "\"coverFileName\": \"cover.jpg\", \"soundRecordings\":")
                .getBytes(StandardCharsets.UTF_8);
    }

    private String deliverWithCover() throws Exception {
        String body = mockMvc.perform(multipart("/api/v1/distributors/" + registerDistributor() + "/releases")
                        .file(new MockMultipartFile("metadata", "", "application/json", withCover("ART-1")))
                        .file(new MockMultipartFile("files", "cover.jpg", null, new byte[] {1, 2, 3}))
                        .file(new MockMultipartFile("files", "01-bomnal.flac", null, FLAC))
                        .file(new MockMultipartFile("files", "02-bomnal-inst.wav", null, WAV)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.cover.status").value("PENDING"))
                .andExpect(jsonPath("$.cover.mediumUrl").isEmpty())
                .andExpect(jsonPath("$.distributorName").isNotEmpty())
                .andExpect(jsonPath("$.tracks.length()").value(2))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.read(body, "$.id");
    }

    private CoverRequest awaitCoverRequest(String releaseId) {
        UUID coverId = covers.find(UUID.fromString(releaseId)).getId();
        for (int attempt = 0; attempt < 10; attempt++) {
            CoverRequest request = rabbitTemplate.receiveAndConvert(
                    CoverQueues.REQUESTS, 5_000, new ParameterizedTypeReference<>() {});
            if (request == null) {
                break;
            }
            if (request.coverId().equals(coverId)) {
                return request;
            }
        }
        throw new AssertionError("No cover request for release " + releaseId);
    }

    /** Delivers a single with two tracks, a FLAC and a WAV, whose availability began in the past. */
    private ResultActions deliver(String distributorId, String distributorReleaseId) throws Exception {
        return mockMvc.perform(multipart("/api/v1/distributors/" + distributorId + "/releases")
                .file(new MockMultipartFile("metadata", "", "application/json", description(distributorReleaseId)))
                .file(new MockMultipartFile("files", "01-bomnal.flac", null, FLAC))
                .file(new MockMultipartFile("files", "02-bomnal-inst.wav", null, WAV)));
    }

    /**
     * The description of that single. It is the metadata part of an HTTP delivery and the
     * release.json of a release folder in an uploaded batch alike.
     */
    private static byte[] description(String distributorReleaseId) {
        return """
                {
                  "distributorReleaseId": "%s",
                  "icpn": "8800000000017",
                  "releaseType": "SINGLE",
                  "displayTitle": "봄날",
                  "displayArtistName": "가수A",
                  "labelName": "봄레이블",
                  "genre": "Ballad",
                  "releaseDate": "2026-03-01",
                  "pLine": "℗ 2026 봄레이블",
                  "validityPeriod": { "startDateTime": "2026-03-01T18:00:00+09:00" },
                  "soundRecordings": [
                    {
                      "discNumber": 1, "sequenceNumber": 1, "isrc": "KRA402600001",
                      "displayTitle": "봄날", "displayArtistName": "가수A",
                      "parentalWarningType": "NOT_EXPLICIT", "titleTrack": true,
                      "contributors": [
                        { "role": "LYRICIST", "name": "김작사" },
                        { "role": "COMPOSER", "name": "이작곡" },
                        { "role": "LYRICIST", "name": "박작사" }
                      ],
                      "fileName": "01-bomnal.flac"
                    },
                    {
                      "discNumber": 1, "sequenceNumber": 2, "isrc": "KRA402600002",
                      "displayTitle": "봄날 (Inst.)", "versionTitle": "Inst.", "displayArtistName": "가수A",
                      "parentalWarningType": "EXPLICIT", "titleTrack": false,
                      "contributors": [],
                      "fileName": "02-bomnal-inst.wav"
                    }
                  ]
                }
                """.formatted(distributorReleaseId).getBytes(StandardCharsets.UTF_8);
    }

    /** Uploads a file to the ingest bucket, as a distributor does. */
    private void drop(String key, byte[] content) {
        s3Client.putObject(request -> request.bucket(ingestProperties.bucket()).key(key),
                RequestBody.fromBytes(content));
    }

    /** The batches the api lists under this batch id. Each test makes up its own batch id. */
    private List<Map<String, Object>> batchesNamed(String batchId) throws Exception {
        String body = mockMvc.perform(get("/api/v1/ingest-batches"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$[?(@.batchId == '" + batchId + "')]");
    }

    /** Stores an original and saves its row straight to the database, with the given age and status. */
    private Upload storedUpload(Instant createdAt, Consumer<Upload> setStatus) {
        Upload upload = new Upload(UUID.randomUUID(), "sample.wav", AudioFormat.WAV, WAV.length, createdAt);
        setStatus.accept(upload);
        putObject(originalKey(upload));
        return uploadRepository.save(upload);
    }

    private String finishTranscode(UUID uploadId) {
        TranscodeJob job = new TranscodeJob(UUID.randomUUID(), uploadId, Instant.now());
        String prefix = "hls/" + uploadId + "/" + job.getId() + "/";
        job.succeed(prefix + "master.m3u8");
        transcodeJobRepository.save(job);
        return prefix;
    }

    private void putHlsFile(String key, String contentType, RequestBody body) {
        s3Client.putObject(request -> request.bucket(s3Properties.bucket()).key(key).contentType(contentType), body);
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
