package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import io.github.yoonki1207.floflow.api.dto.TranscodeJobResponse;
import io.github.yoonki1207.floflow.api.dto.UploadResponse;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import io.github.yoonki1207.floflow.api.repository.UploadRepository.Details;
import io.github.yoonki1207.floflow.common.UploadQueues;
import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import io.github.yoonki1207.floflow.common.UploadValidationResult;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

class UploadServiceTests {

    // The first bytes of each kind of file. "____" stands in for bytes the check ignores.
    private static final String WAV_CONTENT = "RIFF____WAVEfmt ";
    private static final String FLAC_CONTENT = "fLaC____";
    private static final String MP3_CONTENT = "ID3_____________";

    /** A file a distributor uploaded to storage itself, as the ingest of a batch hands it over. */
    private static final DeliveredFile IN_BUCKET = new DeliveredFile.InBucket(
            "drop-bucket", "distributor/batch/album/resources/01.flac", "01.flac", 4_096, "\"track-etag\"");

    // Stand-ins that record calls instead of talking to real storage or a database. The
    // transaction manager stand-in lets the test see where a transaction begins and commits.
    private final S3Client s3Client = mock(S3Client.class);
    private final UploadRepository uploadRepository = mock(UploadRepository.class);
    private final OutboxService outbox = mock(OutboxService.class);
    private final TranscodeJobService transcodeJobService = mock(TranscodeJobService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final UploadService service = new UploadService(
            s3Client, new S3Properties(null, null, null, null, "test-bucket"), uploadRepository,
            outbox, transcodeJobService, new TransactionTemplate(transactionManager));

    @BeforeEach
    void saveReturnsWhatItWasGiven() {
        when(uploadRepository.save(any(Upload.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void storesWavUnderItsNewId() {
        UploadResponse response = service.upload(file("sample.wav", WAV_CONTENT));

        assertThat(response.id()).isNotNull();
        assertThat(response.filename()).isEqualTo("sample.wav");
        assertThat(response.size()).isEqualTo(WAV_CONTENT.length());

        PutObjectRequest stored = storedRequest();
        assertThat(stored.bucket()).isEqualTo("test-bucket");
        assertThat(stored.key()).isEqualTo("originals/" + response.id() + ".wav");
    }

    @Test
    void storesFlacUnderItsNewId() {
        UploadResponse response = service.upload(file("sample.flac", FLAC_CONTENT));

        assertThat(storedRequest().key()).isEqualTo("originals/" + response.id() + ".flac");
    }

    @Test
    void storesUpperCaseExtensionInLowerCase() {
        UploadResponse response = service.upload(file("SAMPLE.WAV", WAV_CONTENT));

        assertThat(response.filename()).isEqualTo("SAMPLE.WAV");
        assertThat(storedRequest().key()).isEqualTo("originals/" + response.id() + ".wav");
    }

    @Test
    void recordsTheUploadAsPending() {
        UploadResponse response = service.upload(file("sample.wav", WAV_CONTENT));

        ArgumentCaptor<Upload> saved = ArgumentCaptor.forClass(Upload.class);
        verify(uploadRepository).save(saved.capture());
        Upload upload = saved.getValue();
        assertThat(upload.getId()).isEqualTo(response.id());
        assertThat(upload.getOriginalFilename()).isEqualTo("sample.wav");
        assertThat(upload.getFormat()).isEqualTo(AudioFormat.WAV);
        assertThat(upload.getSizeBytes()).isEqualTo(WAV_CONTENT.length());
        assertThat(upload.getStatus()).isEqualTo(UploadStatus.PENDING);
        assertThat(upload.getCreatedAt()).isEqualTo(response.createdAt()).isNotNull();
        assertThat(response.status()).isEqualTo(UploadStatus.PENDING);
    }

    @Test
    void queuesARequestToCheckTheStoredFile() {
        UploadResponse response = service.upload(file("sample.wav", WAV_CONTENT));

        Object request = new UploadValidationRequest(response.id(), "originals/" + response.id() + ".wav");
        verify(outbox).enqueue(UploadQueues.VALIDATION_REQUESTS, request);
    }

    @Test
    void savesTheRowAndTheRequestInOneTransactionAfterStoringTheFile() {
        service.upload(file("sample.wav", WAV_CONTENT));

        // The file first, outside the transaction; then the row and the request inside one.
        InOrder order = inOrder(s3Client, transactionManager, uploadRepository, outbox);
        order.verify(s3Client).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        order.verify(transactionManager).getTransaction(any());
        order.verify(uploadRepository).save(any(Upload.class));
        order.verify(outbox).enqueue(any(), any());
        order.verify(transactionManager).commit(any());
    }

    @Test
    void storeOnlyPutsTheFileInStorage() {
        UploadService.StoredOriginal original = service.store(
                new DeliveredFile.Sent(file("sample.flac", FLAC_CONTENT)), AudioFormat.FLAC);

        assertThat(storedRequest().key()).isEqualTo("originals/" + original.id() + ".flac");
        assertThat(original.filename()).isEqualTo("sample.flac");
        assertThat(original.format()).isEqualTo(AudioFormat.FLAC);
        assertThat(original.sizeBytes()).isEqualTo(FLAC_CONTENT.length());
        // No row and no request yet; record() writes them, inside the caller's transaction.
        verifyNoInteractions(uploadRepository, outbox, transactionManager);
    }

    @Test
    void checksAFileInABucketByReadingOnlyItsFirstBytes() {
        when(s3Client.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(ResponseBytes.fromByteArray(
                GetObjectResponse.builder().build(), FLAC_CONTENT.getBytes(StandardCharsets.UTF_8)));

        AudioFormat format = service.check(IN_BUCKET);

        assertThat(format).isEqualTo(AudioFormat.FLAC);
        ArgumentCaptor<GetObjectRequest> read = ArgumentCaptor.forClass(GetObjectRequest.class);
        verify(s3Client).getObjectAsBytes(read.capture());
        assertThat(read.getValue().bucket()).isEqualTo("drop-bucket");
        assertThat(read.getValue().key()).isEqualTo("distributor/batch/album/resources/01.flac");
        assertThat(read.getValue().ifMatch()).isEqualTo("\"track-etag\"");
        // 12 bytes, however large the file is.
        assertThat(read.getValue().range()).isEqualTo("bytes=0-11");
    }

    @Test
    void refusesAFileInABucketWhoseContentIsNotItsFormat() {
        when(s3Client.getObjectAsBytes(any(GetObjectRequest.class))).thenReturn(ResponseBytes.fromByteArray(
                GetObjectResponse.builder().build(), MP3_CONTENT.getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> service.check(IN_BUCKET))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getReason()).isEqualTo("The file content is not a valid FLAC file.");
                });
    }

    @Test
    void storesAFileInABucketByCopyingItInsideTheStorage() {
        UploadService.StoredOriginal original = service.store(IN_BUCKET, AudioFormat.FLAC);

        ArgumentCaptor<CopyObjectRequest> copy = ArgumentCaptor.forClass(CopyObjectRequest.class);
        verify(s3Client).copyObject(copy.capture());
        assertThat(copy.getValue().sourceBucket()).isEqualTo("drop-bucket");
        assertThat(copy.getValue().sourceKey()).isEqualTo("distributor/batch/album/resources/01.flac");
        assertThat(copy.getValue().copySourceIfMatch()).isEqualTo("\"track-etag\"");
        assertThat(copy.getValue().destinationBucket()).isEqualTo("test-bucket");
        assertThat(copy.getValue().destinationKey()).isEqualTo("originals/" + original.id() + ".flac");
        assertThat(original.filename()).isEqualTo("01.flac");
        assertThat(original.sizeBytes()).isEqualTo(4_096);
        // The file's bytes are never sent from here.
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void listsUploadsInTheOrderTheRepositoryGivesThem() {
        Upload newer = upload("b.flac", AudioFormat.FLAC);
        Upload older = upload("a.wav", AudioFormat.WAV);
        when(uploadRepository.findAllDetailsNewestFirst()).thenReturn(List.of(
                new Details(newer, null, null), new Details(older, null, null)));

        List<UploadResponse> uploads = service.list();

        assertThat(uploads).extracting(UploadResponse::filename).containsExactly("b.flac", "a.wav");
        assertThat(uploads.get(0).id()).isEqualTo(newer.getId());
    }

    @Test
    void listsEachUploadWithItsNewestTranscodeJob() {
        Upload transcoded = upload("b.flac", AudioFormat.FLAC);
        Upload waiting = upload("a.wav", AudioFormat.WAV);
        TranscodeJob job = new TranscodeJob(UUID.randomUUID(), transcoded.getId(), Instant.now());
        job.succeed("hls/u/j/master.m3u8");
        when(uploadRepository.findAllDetailsNewestFirst()).thenReturn(List.of(
                new Details(transcoded, null, null), new Details(waiting, null, null)));
        when(transcodeJobService.latestJobs(List.of(transcoded.getId(), waiting.getId())))
                .thenReturn(Map.of(transcoded.getId(), job));

        List<UploadResponse> uploads = service.list();

        assertThat(uploads.get(0).transcode())
                .isEqualTo(new TranscodeJobResponse(job.getId(), TranscodeJobStatus.SUCCEEDED, "hls/u/j/master.m3u8"));
        assertThat(uploads.get(1).transcode()).isNull();
    }

    @Test
    void getsOneUpload() {
        Upload upload = upload("a.wav", AudioFormat.WAV);
        when(uploadRepository.findDetails(upload.getId())).thenReturn(Optional.of(new Details(upload, null, null)));

        UploadResponse response = service.get(upload.getId());

        assertThat(response.filename()).isEqualTo("a.wav");
        assertThat(response.transcode()).isNull();
    }

    @Test
    void getsOneUploadWithItsNewestTranscodeJob() {
        Upload upload = upload("a.wav", AudioFormat.WAV);
        TranscodeJob job = new TranscodeJob(UUID.randomUUID(), upload.getId(), Instant.now());
        when(uploadRepository.findDetails(upload.getId())).thenReturn(Optional.of(new Details(upload, null, null)));
        when(transcodeJobService.latestJob(upload.getId())).thenReturn(Optional.of(job));

        assertThat(service.get(upload.getId()).transcode())
                .isEqualTo(new TranscodeJobResponse(job.getId(), TranscodeJobStatus.QUEUED, null));
    }

    @Test
    void answersNotFoundForAnUnknownId() {
        UUID unknown = UUID.randomUUID();
        when(uploadRepository.findDetails(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(unknown))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void marksAnUploadReadyAndStartsItsTranscodingWhenTheWorkerAcceptsIt() {
        Upload upload = upload("a.wav", AudioFormat.WAV);
        when(uploadRepository.findById(upload.getId())).thenReturn(Optional.of(upload));

        service.applyValidationResult(UploadValidationResult.valid(upload.getId()));

        assertThat(upload.getStatus()).isEqualTo(UploadStatus.READY);
        assertThat(upload.getFailureReason()).isNull();
        verify(uploadRepository).save(upload);
        verify(transcodeJobService).start(upload);
    }

    @Test
    void savesTheStatusAndTheTranscodeRequestInOneTransaction() {
        Upload upload = upload("a.wav", AudioFormat.WAV);
        when(uploadRepository.findById(upload.getId())).thenReturn(Optional.of(upload));

        service.applyValidationResult(UploadValidationResult.valid(upload.getId()));

        InOrder order = inOrder(transactionManager, uploadRepository, transcodeJobService);
        order.verify(transactionManager).getTransaction(any());
        order.verify(uploadRepository).save(upload);
        order.verify(transcodeJobService).start(upload);
        order.verify(transactionManager).commit(any());
    }

    @Test
    void savesNothingWhenTheTranscodeRequestCannotBeSaved() {
        Upload upload = upload("a.wav", AudioFormat.WAV);
        when(uploadRepository.findById(upload.getId())).thenReturn(Optional.of(upload));
        doThrow(new IllegalStateException("database is down")).when(transcodeJobService).start(upload);

        // The exception reaches the listener, which retries the verdict; the READY status is rolled back.
        assertThatThrownBy(() -> service.applyValidationResult(UploadValidationResult.valid(upload.getId())))
                .hasMessage("database is down");
        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void startsNoSecondJobWhenThePassingVerdictArrivesAgain() {
        // For example, the upload was checked again because the worker was slow, and both checks passed.
        Upload upload = upload("a.wav", AudioFormat.WAV);
        upload.markReady();
        when(uploadRepository.findById(upload.getId())).thenReturn(Optional.of(upload));

        service.applyValidationResult(UploadValidationResult.valid(upload.getId()));

        assertThat(upload.getStatus()).isEqualTo(UploadStatus.READY);
        verify(transcodeJobService, never()).start(any());
    }

    @Test
    void rejectsAnUploadWithTheWorkersReason() {
        Upload upload = upload("a.wav", AudioFormat.WAV);
        when(uploadRepository.findById(upload.getId())).thenReturn(Optional.of(upload));

        service.applyValidationResult(UploadValidationResult.invalid(upload.getId(), "Not PCM."));

        assertThat(upload.getStatus()).isEqualTo(UploadStatus.REJECTED);
        assertThat(upload.getFailureReason()).isEqualTo("Not PCM.");
        verify(uploadRepository).save(upload);
        verify(transcodeJobService, never()).start(any());
    }

    @Test
    void aPassingVerdictThatArrivesLateReplacesFailedAndStartsTranscoding() {
        // For example, the upload passed its deadline while RabbitMQ was down, and the check ran later.
        Upload upload = upload("a.wav", AudioFormat.WAV);
        upload.fail(PendingUploadTimeout.TIMED_OUT_REASON);
        when(uploadRepository.findById(upload.getId())).thenReturn(Optional.of(upload));

        service.applyValidationResult(UploadValidationResult.valid(upload.getId()));

        assertThat(upload.getStatus()).isEqualTo(UploadStatus.READY);
        assertThat(upload.getFailureReason()).isNull();
        verify(transcodeJobService).start(upload);
    }

    @Test
    void aPassingVerdictReplacesRejectedAndStartsTranscoding() {
        // For example, ffprobe ran out of memory on the first check of a good file, and a second
        // check of the same upload passed.
        Upload upload = upload("a.wav", AudioFormat.WAV);
        upload.reject("The file could not be read as audio.");
        when(uploadRepository.findById(upload.getId())).thenReturn(Optional.of(upload));

        service.applyValidationResult(UploadValidationResult.valid(upload.getId()));

        assertThat(upload.getStatus()).isEqualTo(UploadStatus.READY);
        assertThat(upload.getFailureReason()).isNull();
        verify(transcodeJobService).start(upload);
    }

    @Test
    void ignoresARejectionThatArrivesAfterTheUploadPassed() {
        // The same case in the other order: the first check passed, and the second check failed.
        Upload upload = upload("a.wav", AudioFormat.WAV);
        upload.markReady();
        when(uploadRepository.findById(upload.getId())).thenReturn(Optional.of(upload));

        service.applyValidationResult(UploadValidationResult.invalid(upload.getId(), "The file could not be read as audio."));

        assertThat(upload.getStatus()).isEqualTo(UploadStatus.READY);
        assertThat(upload.getFailureReason()).isNull();
        verify(uploadRepository, never()).save(any(Upload.class));
        verify(transcodeJobService, never()).start(any());
    }

    @Test
    void ignoresAVerdictForAnUnknownUpload() {
        UUID unknown = UUID.randomUUID();
        when(uploadRepository.findById(unknown)).thenReturn(Optional.empty());

        service.applyValidationResult(UploadValidationResult.valid(unknown));

        verify(uploadRepository, never()).save(any(Upload.class));
        verify(transcodeJobService, never()).start(any());
    }

    @Test
    void marksAPendingUploadFailedWhenTheWorkerGivesUp() {
        // Which uploads change is decided by the UPDATE statement; ApiApplicationTests runs it
        // against MySQL.
        UUID id = UUID.randomUUID();

        service.markValidationFailed(id);

        verify(uploadRepository).failIfPending(id, UploadService.VALIDATION_FAILED_REASON);
        verify(uploadRepository, never()).save(any(Upload.class));
    }

    @Test
    void rejectsUnsupportedExtension() {
        assertRejected(file("sample.mp3", MP3_CONTENT), "Only .wav and .flac files are accepted.");
    }

    @Test
    void rejectsFileWithoutName() {
        assertRejected(file(null, WAV_CONTENT), "Only .wav and .flac files are accepted.");
    }

    @Test
    void rejectsContentOfAnotherFormat() {
        assertRejected(file("renamed.wav", MP3_CONTENT), "The file content is not a valid WAV file.");
        assertRejected(file("renamed.flac", WAV_CONTENT), "The file content is not a valid FLAC file.");
    }

    @Test
    void rejectsEmptyFile() {
        assertRejected(file("empty.wav", ""), "The file content is not a valid WAV file.");
    }

    /** The one request the service sent to storage. */
    private PutObjectRequest storedRequest() {
        ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3Client).putObject(request.capture(), any(RequestBody.class));
        return request.getValue();
    }

    /** A rejected file must fail with 400 and must reach no storage, database, or queue. */
    private void assertRejected(MockMultipartFile file, String reason) {
        assertThatThrownBy(() -> service.upload(file))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getReason()).isEqualTo(reason);
                });
        verifyNoInteractions(s3Client, uploadRepository, outbox, transcodeJobService, transactionManager);
    }

    private static Upload upload(String filename, AudioFormat format) {
        return new Upload(UUID.randomUUID(), filename, format, 10, Instant.parse("2026-01-01T00:00:00Z"));
    }

    private static MockMultipartFile file(String filename, String content) {
        return new MockMultipartFile("file", filename, null, content.getBytes(StandardCharsets.US_ASCII));
    }

}
