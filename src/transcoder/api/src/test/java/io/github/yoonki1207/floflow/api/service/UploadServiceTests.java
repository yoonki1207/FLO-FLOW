package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.yoonki1207.floflow.api.dto.UploadResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

class UploadServiceTests {

    // The first bytes of each kind of file. "____" stands in for bytes the check ignores.
    private static final String WAV_CONTENT = "RIFF____WAVEfmt ";
    private static final String FLAC_CONTENT = "fLaC____";
    private static final String MP3_CONTENT = "ID3_____________";

    private final UploadService service = new UploadService();

    @Test
    void acceptsWav() {
        UploadResponse response = service.upload(file("sample.wav", WAV_CONTENT));

        assertThat(response.filename()).isEqualTo("sample.wav");
        assertThat(response.size()).isEqualTo(WAV_CONTENT.length());
    }

    @Test
    void acceptsFlac() {
        UploadResponse response = service.upload(file("sample.flac", FLAC_CONTENT));

        assertThat(response.filename()).isEqualTo("sample.flac");
    }

    @Test
    void ignoresExtensionCase() {
        UploadResponse response = service.upload(file("SAMPLE.WAV", WAV_CONTENT));

        assertThat(response.filename()).isEqualTo("SAMPLE.WAV");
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

    private void assertRejected(MockMultipartFile file, String reason) {
        assertThatThrownBy(() -> service.upload(file))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getReason()).isEqualTo(reason);
                });
    }

    private static MockMultipartFile file(String filename, String content) {
        return new MockMultipartFile("file", filename, null, content.getBytes(StandardCharsets.US_ASCII));
    }

}
