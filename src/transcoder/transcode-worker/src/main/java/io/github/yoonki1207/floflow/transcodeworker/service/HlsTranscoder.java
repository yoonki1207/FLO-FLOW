package io.github.yoonki1207.floflow.transcodeworker.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;

/**
 * Turns an original audio file into HLS for streaming: AAC at several bitrates, each cut into
 * six-second fMP4 segments with its own playlist, plus a master playlist that lists them so a
 * player can switch between bitrates. ffmpeg must be installed and on the PATH.
 */
@Service
public class HlsTranscoder {

    /** The bitrates made from every original, in kbps. Each becomes a folder such as 128k/. */
    static final List<Integer> BITRATES_KBPS = List.of(64, 128, 256);

    static final String MASTER_PLAYLIST = "master.m3u8";

    /** Long enough for a 1 GB original, which is about 100 minutes of CD-quality audio. */
    private static final long TIMEOUT_MINUTES = 10;

    /** How much of ffmpeg's error output goes into the exception message. */
    private static final int MAX_ERROR_LENGTH = 1000;

    /**
     * Writes the HLS files for the original into the output directory, which must exist and be
     * empty: master.m3u8, and for each bitrate a folder such as 128k/ that holds index.m3u8, an
     * init file, and the segments.
     *
     * @throws IllegalStateException if ffmpeg fails or does not finish in time
     */
    public void transcode(Path original, Path outputDirectory) {
        Path errorLog = null;
        try {
            // ffmpeg's error output goes to a file, not a pipe. On a damaged file it can print an
            // error for every frame; a pipe nobody reads would fill and stall it until the timeout.
            errorLog = Files.createTempFile("ffmpeg-", ".log");
            Process process = new ProcessBuilder(command(original, outputDirectory))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(errorLog.toFile())
                    .start();

            if (!process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IllegalStateException("ffmpeg did not finish within " + TIMEOUT_MINUTES + " minutes");
            }
            if (process.exitValue() != 0) {
                throw new IllegalStateException(
                        "ffmpeg failed with exit code " + process.exitValue() + ": " + lastPart(errorLog));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for ffmpeg", e);
        } finally {
            deleteQuietly(errorLog);
        }
    }

    static List<String> command(Path original, Path outputDirectory) {
        List<String> command = new ArrayList<>(List.of(
                "ffmpeg",
                // Never wait for keyboard input, and print errors only.
                "-nostdin", "-v", "error",
                // Local files only, so a crafted file cannot make ffmpeg fetch something else.
                "-protocol_whitelist", "file",
                "-i", original.toString()));

        // One output stream per bitrate, each from the original's first audio stream. Taking
        // audio only also leaves out cover art embedded in the file.
        for (int i = 0; i < BITRATES_KBPS.size(); i++) {
            command.addAll(List.of("-map", "0:a:0"));
        }

        // AAC as 44.1 kHz stereo whatever the original is. A 192 kHz original would otherwise
        // become 96 kHz AAC, and a 5.1 original six-channel AAC, both poor at these bitrates.
        command.addAll(List.of("-c:a", "aac", "-ar", "44100", "-ac", "2"));
        for (int i = 0; i < BITRATES_KBPS.size(); i++) {
            command.addAll(List.of("-b:a:" + i, BITRATES_KBPS.get(i) + "k"));
        }

        // HLS: six-second fMP4 segments, a complete playlist per bitrate (vod), and a master
        // playlist. %v is replaced by each stream's name from the stream map, such as 128k.
        command.addAll(List.of(
                "-f", "hls",
                "-hls_time", "6",
                "-hls_playlist_type", "vod",
                "-hls_segment_type", "fmp4",
                "-hls_segment_filename", outputDirectory.resolve("%v/segment_%03d.m4s").toString(),
                "-master_pl_name", MASTER_PLAYLIST,
                "-var_stream_map", streamMap(),
                outputDirectory.resolve("%v/index.m3u8").toString()));
        return command;
    }

    /** Names each output stream after its bitrate: "a:0,name:64k a:1,name:128k a:2,name:256k". */
    private static String streamMap() {
        return IntStream.range(0, BITRATES_KBPS.size())
                .mapToObj(i -> "a:" + i + ",name:" + BITRATES_KBPS.get(i) + "k")
                .collect(Collectors.joining(" "));
    }

    /** The end of the file, where ffmpeg writes the error that stopped it. */
    private static String lastPart(Path file) throws IOException {
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).strip();
        return text.substring(Math.max(0, text.length() - MAX_ERROR_LENGTH));
    }

    private static void deleteQuietly(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            // A leftover log file is not worth failing the transcode for.
        }
    }

}
