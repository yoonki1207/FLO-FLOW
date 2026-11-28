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
     * @return what ffprobe found, or empty when it could not read the file as media
     */
    public Optional<ProbedAudio> probe(Path file) {
        List<String> command = List.of(
                "ffprobe",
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
            if (process.exitValue() != 0) {
                return Optional.empty();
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
