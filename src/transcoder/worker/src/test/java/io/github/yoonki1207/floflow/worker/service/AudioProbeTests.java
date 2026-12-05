package io.github.yoonki1207.floflow.worker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.yoonki1207.floflow.worker.TestAudio;
import io.github.yoonki1207.floflow.worker.service.AudioProbe.ProbedAudio;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the real ffprobe on files made by the real ffmpeg, so both must be installed.
 */
class AudioProbeTests {

    private final AudioProbe audioProbe = new AudioProbe();

    @TempDir
    Path directory;

    @Test
    void readsPcmWav() {
        Path file = TestAudio.tone(directory, "tone.wav");

        assertThat(audioProbe.probe(file)).contains(new ProbedAudio("wav", "pcm_s16le"));
    }

    @Test
    void readsFlac() {
        Path file = TestAudio.tone(directory, "tone.flac");

        assertThat(audioProbe.probe(file)).contains(new ProbedAudio("flac", "flac"));
    }

    @Test
    void readsTheRealCodecInsideAWavFile() {
        Path file = TestAudio.tone(directory, "tone.wav", "-c:a", "adpcm_ms");

        assertThat(audioProbe.probe(file)).contains(new ProbedAudio("wav", "adpcm_ms"));
    }

    @Test
    void judgesByContentNotByFileName() throws Exception {
        Path flac = TestAudio.tone(directory, "tone.flac");
        Path renamed = Files.move(flac, directory.resolve("no-extension"));

        assertThat(audioProbe.probe(renamed)).contains(new ProbedAudio("flac", "flac"));
    }

    @Test
    void returnsEmptyForAFileThatIsNotMedia() throws Exception {
        Path file = Files.writeString(directory.resolve("notes.wav"), "this is just text, not audio");

        assertThat(audioProbe.probe(file)).isEmpty();
    }

    @Test
    void returnsEmptyForAWavFileDamagedAfterItsHeader() throws Exception {
        // The api only checks the first 12 bytes, so a file like this reaches the worker.
        Path file = Files.writeString(directory.resolve("damaged"), "RIFF$\0\0\0WAVEgarbage-after-the-header");

        assertThat(audioProbe.probe(file)).isEmpty();
    }

    @Test
    void throwsWhenFfprobeIsKilledBeforeItJudgesTheFile() throws Exception {
        Path file = TestAudio.tone(directory, "tone.wav");
        // Stands in for ffprobe and kills itself, as the operating system would when memory runs out.
        Path killed = Files.writeString(directory.resolve("ffprobe"), "#!/bin/sh\nkill -KILL $$\n");
        assertThat(killed.toFile().setExecutable(true)).isTrue();

        assertThatThrownBy(() -> new AudioProbe(killed.toString()).probe(file))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exit code 137");
    }

}
