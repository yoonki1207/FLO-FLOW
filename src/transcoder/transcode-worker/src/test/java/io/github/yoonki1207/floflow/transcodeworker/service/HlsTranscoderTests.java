package io.github.yoonki1207.floflow.transcodeworker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.yoonki1207.floflow.transcodeworker.TestAudio;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the real ffmpeg on files it made, and reads the results with the real ffprobe, so both
 * must be installed.
 */
class HlsTranscoderTests {

    private final HlsTranscoder transcoder = new HlsTranscoder();

    @TempDir
    Path directory;

    @Test
    void makesAPlaylistAndSegmentsForEachBitrate() throws IOException {
        Path output = transcode(TestAudio.tone(directory, "tone.wav"));

        for (String bitrate : List.of("64k", "128k", "256k")) {
            String playlist = Files.readString(output.resolve(bitrate + "/index.m3u8"));
            // A complete playlist: 13 seconds of audio in six-second segments is three segments.
            assertThat(playlist)
                    .contains("#EXT-X-PLAYLIST-TYPE:VOD", "#EXT-X-ENDLIST",
                            "segment_000.m4s", "segment_001.m4s", "segment_002.m4s")
                    .doesNotContain("segment_003.m4s");
            assertThat(output.resolve(bitrate + "/segment_002.m4s")).isNotEmptyFile();
        }
    }

    @Test
    void listsEveryBitrateInTheMasterPlaylist() throws IOException {
        Path output = transcode(TestAudio.tone(directory, "tone.flac"));

        String master = Files.readString(output.resolve("master.m3u8"));

        assertThat(master).contains("64k/index.m3u8", "128k/index.m3u8", "256k/index.m3u8");
        // mp4a.40.2 is AAC-LC, which players use to decide before downloading a segment.
        assertThat(master).contains("CODECS=\"mp4a.40.2\"");
    }

    @Test
    void makesStereo44kHzAacFromAHighResolutionSurroundOriginalWithCoverArt() throws IOException {
        Path original = TestAudio.tone(directory, "hires.flac",
                "-f", "lavfi", "-i", "color=c=red:s=64x64:d=1",
                "-map", "0:a", "-map", "1:v", "-frames:v", "1", "-c:v", "png", "-disposition:v", "attached_pic",
                "-ar", "192000", "-ac", "6", "-c:a", "flac", "-sample_fmt", "s32");

        Path output = transcode(original);

        for (String bitrate : List.of("64k", "128k", "256k")) {
            // Only one stream, so the cover art was left out.
            assertThat(streams(output.resolve(bitrate + "/index.m3u8"))).containsExactly("aac,audio,44100,2");
        }
    }

    @Test
    void reportsFfmpegsErrorWhenTheOriginalIsNotAudio() throws IOException {
        Path original = Files.writeString(directory.resolve("broken.wav"), "RIFF....WAVE but no audio after it");

        assertThatThrownBy(() -> transcode(original))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ffmpeg failed with exit code")
                .hasMessageContaining("Invalid data found");
    }

    private Path transcode(Path original) throws IOException {
        Path output = Files.createDirectory(directory.resolve("hls"));
        transcoder.transcode(original, output);
        return output;
    }

    /** Each stream ffprobe finds, as "codec,type,sample rate,channels". */
    private static List<String> streams(Path playlist) throws IOException {
        Process process = new ProcessBuilder("ffprobe", "-v", "error",
                "-show_entries", "stream=codec_type,codec_name,sample_rate,channels",
                "-of", "csv=p=0", playlist.toString())
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        // For a playlist, ffprobe prints each stream twice, so the duplicates are dropped.
        return output.lines().filter(line -> !line.isBlank()).distinct().toList();
    }

}
