package io.github.yoonki1207.floflow.worker;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Makes small audio files for tests with ffmpeg, so no audio files are kept in git.
 */
public final class TestAudio {

    private TestAudio() {
    }

    /**
     * Writes a one-second tone. The file extension picks the container.
     *
     * @param codecOptions extra ffmpeg options, such as "-c:a", "adpcm_ms" to pick a codec
     */
    public static Path tone(Path directory, String filename, String... codecOptions) {
        Path file = directory.resolve(filename);

        List<String> command = new ArrayList<>(List.of(
                "ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "sine=frequency=440:duration=1"));
        command.addAll(List.of(codecOptions));
        command.add(file.toString());

        try {
            int exitCode = new ProcessBuilder(command).inheritIO().start().waitFor();
            if (exitCode != 0) {
                throw new IllegalStateException("ffmpeg failed with exit code " + exitCode);
            }
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

}
