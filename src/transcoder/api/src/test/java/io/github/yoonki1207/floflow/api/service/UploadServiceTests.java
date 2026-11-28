package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.dto.UploadResponse;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

class UploadServiceTests {

    // The first bytes of each kind of file. "____" stands in for bytes the check ignores.
    private static final String WAV_CONTENT = "RIFF____WAVEfmt ";
    private static final String FLAC_CONTENT = "fLaC____";
    private static final String MP3_CONTENT = "ID3_____________";

    // Stand-ins that record calls instead of talking to real storage or a real database.
    private final S3Client s3Client = mock(S3Client.class);
    private final UploadRepository uploadRepository = mock(UploadRepository.class);
    private final UploadService service = new UploadService(
            s3Client, new S3Properties(null, null, null, null, "test-bucket"), uploadRepository);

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
    void recordsTheUpload() {
        UploadResponse response = service.upload(file("sample.wav", WAV_CONTENT));

        ArgumentCaptor<Upload> saved = ArgumentCaptor.forClass(Upload.class);
        verify(uploadRepository).save(saved.capture());
        Upload upload = saved.getValue();
        assertThat(upload.getId()).isEqualTo(response.id());
        assertThat(upload.getOriginalFilename()).isEqualTo("sample.wav");
        assertThat(upload.getFormat()).isEqualTo(AudioFormat.WAV);
        assertThat(upload.getSizeBytes()).isEqualTo(WAV_CONTENT.length());
        assertThat(upload.getCreatedAt()).isEqualTo(response.createdAt()).isNotNull();
    }

    @Test
    void listsUploadsInTheOrderTheRepositoryGivesThem() {
        Upload newer = new Upload(UUID.randomUUID(), "b.flac", AudioFormat.FLAC, 20, Instant.parse("2026-01-02T00:00:00Z"));
        Upload older = new Upload(UUID.randomUUID(), "a.wav", AudioFormat.WAV, 10, Instant.parse("2026-01-01T00:00:00Z"));
        when(uploadRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(newer, older));

        List<UploadResponse> uploads = service.list();

        assertThat(uploads).extracting(UploadResponse::filename).containsExactly("b.flac", "a.wav");
        assertThat(uploads.get(0).id()).isEqualTo(newer.getId());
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

    /** A rejected file must fail with 400 and must reach neither storage nor the database. */
    private void assertRejected(MockMultipartFile file, String reason) {
        assertThatThrownBy(() -> service.upload(file))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getReason()).isEqualTo(reason);
                });
        verifyNoInteractions(s3Client, uploadRepository);
    }

    private static MockMultipartFile file(String filename, String content) {
        return new MockMultipartFile("file", filename, null, content.getBytes(StandardCharsets.US_ASCII));
    }

}
