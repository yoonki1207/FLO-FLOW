package io.github.yoonki1207.floflow.worker.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Asks ffprobe what a file really contains. ffprobe must be installed and on the PATH.
 */
@Component
public class AudioProbe {

    private static final long TIMEOUT_SECONDS = 30;

    /** The exit code ffprobe uses when it read the input and could not make sense of it. */
    private static final int UNREADABLE_INPUT = 1;

    private final String ffprobe;

    public AudioProbe() {
        this("ffprobe");
    }

    /** Runs the given program in place of ffprobe, so a test can stand in one that is killed. */
    AudioProbe(String ffprobe) {
        this.ffprobe = ffprobe;
    }

    /**
     * What ffprobe found.
     *
     * @param formatName the container, such as "wav" or "flac"
     * @param codecName the codec of the first audio stream, such as "pcm_s16le", or null when
     *                  the file has no audio stream
     */
    public record ProbedAudio(String formatName, String codecName) {
    }

    /**
     * Runs ffprobe on a local file. The uploaded file is only read as data; it is never run.
     *
     * @return what ffprobe found, or empty when ffprobe read the file and could not make sense of it
     * @throws IllegalStateException when ffprobe did not finish in time, or stopped before it
     *         judged the file
     */
    public Optional<ProbedAudio> probe(Path file) {
        List<String> command = List.of(
                ffprobe,
                "-v", "error",
                // Local files only, so a crafted file cannot make ffprobe fetch something else.
                "-protocol_whitelist", "file",
                "-select_streams", "a:0",
                "-show_entries", "format=format_name:stream=codec_name",
                "-of", "default=noprint_wrappers=1",
                file.toString());

        try {
            Process process = new ProcessBuilder(command)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();

            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IllegalStateException("ffprobe did not finish within " + TIMEOUT_SECONDS + " seconds");
            }
            int exitCode = process.exitValue();
            if (exitCode == UNREADABLE_INPUT) {
                return Optional.empty();
            }
            if (exitCode != 0) {
                // ffprobe stopped before judging the file, for example killed by the operating
                // system when memory ran out. Java reports such a process as 128 + the signal
                // number (137 for SIGKILL). The file may be fine, so this throws: the listener
                // retries, and if every retry fails the request goes to its dead-letter queue and
                // the upload is marked FAILED, not REJECTED.
                throw new IllegalStateException(
                        "ffprobe stopped with exit code " + exitCode + " before it judged the file");
            }

            // The output is a few short lines, such as "codec_name=pcm_s16le" and "format_name=wav".
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> values = parse(output);
            return Optional.of(new ProbedAudio(values.get("format_name"), values.get("codec_name")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for ffprobe", e);
        }
    }

    private static Map<String, String> parse(String output) {
        Map<String, String> values = new HashMap<>();
        for (String line : output.split("\\R")) {
            int separator = line.indexOf('=');
            if (separator > 0) {
                values.put(line.substring(0, separator), line.substring(separator + 1));
            }
        }
        return values;
    }

}
