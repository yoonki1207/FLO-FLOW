package io.github.yoonki1207.floflow.worker.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.yoonki1207.floflow.common.UploadValidationResult;
import io.github.yoonki1207.floflow.worker.service.AudioProbe.ProbedAudio;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Checks the decision only: given what ffprobe found, is the file acceptable?
 */
class UploadValidationServiceTests {

    private static final UUID ID = UUID.randomUUID();

    @Test
    void acceptsPcmInAWavFile() {
        assertThat(verdict("originals/x.wav", new ProbedAudio("wav", "pcm_s16le")))
                .isEqualTo(UploadValidationResult.valid(ID));
        assertThat(verdict("originals/x.wav", new ProbedAudio("wav", "pcm_s24le")))
                .isEqualTo(UploadValidationResult.valid(ID));
    }

    @Test
    void acceptsFlacInAFlacFile() {
        assertThat(verdict("originals/x.flac", new ProbedAudio("flac", "flac")))
                .isEqualTo(UploadValidationResult.valid(ID));
    }

    @Test
    void rejectsAWavFileThatDoesNotHoldPcm() {
        assertThat(verdict("originals/x.wav", new ProbedAudio("wav", "adpcm_ms")))
                .isEqualTo(UploadValidationResult.invalid(ID,
                        "Expected PCM audio in a WAV file, but found adpcm_ms audio in a wav file."));
    }

    @Test
    void rejectsContentThatDoesNotMatchTheKey() {
        assertThat(verdict("originals/x.wav", new ProbedAudio("flac", "flac")))
                .isEqualTo(UploadValidationResult.invalid(ID,
                        "Expected PCM audio in a WAV file, but found flac audio in a flac file."));
        assertThat(verdict("originals/x.flac", new ProbedAudio("wav", "pcm_s16le")))
                .isEqualTo(UploadValidationResult.invalid(ID,
                        "Expected FLAC audio in a FLAC file, but found pcm_s16le audio in a wav file."));
    }

    @Test
    void rejectsAFileWithNoAudioStream() {
        assertThat(verdict("originals/x.wav", new ProbedAudio("wav", null)))
                .isEqualTo(UploadValidationResult.invalid(ID, "The file has no audio stream."));
    }

    @Test
    void rejectsAFileFfprobeCouldNotRead() {
        assertThat(UploadValidationService.verdict(ID, "originals/x.wav", Optional.empty()))
                .isEqualTo(UploadValidationResult.invalid(ID, "The file could not be read as audio."));
    }

    private static UploadValidationResult verdict(String objectKey, ProbedAudio probed) {
        return UploadValidationService.verdict(ID, objectKey, Optional.of(probed));
    }

}
