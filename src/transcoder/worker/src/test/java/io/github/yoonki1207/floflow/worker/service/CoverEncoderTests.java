package io.github.yoonki1207.floflow.worker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.yoonki1207.floflow.common.CoverRequest;
import io.github.yoonki1207.floflow.common.CoverResult;
import io.github.yoonki1207.floflow.common.CoverResult.Status;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CoverEncoderTests {

    private final CoverEncoder encoder = new CoverEncoder();

    @TempDir
    Path directory;

    @ParameterizedTest
    @CsvSource({"jpg, 600, 150, 500", "png, 256, 150, 256", "jpg, 100, 100, 100"})
    void makesTwoWebpImagesWithoutEnlargingTheOriginal(String format, int side, int thumbnail, int medium)
            throws Exception {
        Path original = image(format, side, side);
        CoverRequest request = request(format);

        CoverResult result = encoder.encode(request, original);

        assertThat(result).isEqualTo(new CoverResult(request.coverId(), Status.SUCCEEDED, side, side, null));
        assertWebp("150.webp", thumbnail);
        assertWebp("500.webp", medium);
    }

    @ParameterizedTest
    @CsvSource({"jpg, png", "png, jpg"})
    void rejectsImagesWithTheWrongExtension(String format, String extension) throws IOException {
        CoverResult result = encoder.encode(request(extension), image(format, 300, 300));

        assertThat(result.status()).isEqualTo(Status.REJECTED);
        assertThat(result.failureReason()).isNotBlank();
        assertThat(directory.resolve("150.webp")).doesNotExist();
    }

    @ParameterizedTest
    @CsvSource({"200, 300", "4097, 4097"})
    void rejectsInvalidDimensionsBeforeStartingCwebp(int width, int height) throws IOException {
        CoverEncoder noEncoder = new CoverEncoder("must-not-run");
        CoverResult result = noEncoder.encode(request("png"), image("png", width, height));

        assertThat(result.status()).isEqualTo(Status.REJECTED);
        assertThat(result.originalWidth()).isEqualTo(width);
        assertThat(result.originalHeight()).isEqualTo(height);
    }

    @ParameterizedTest
    @CsvSource({"png, 48", "jpg, -2"})
    void rejectsTruncatedImagesWithValidHeaders(String format, int end) throws IOException {
        Path original = image(format, 600, 600);
        try (var channel = Files.newByteChannel(original, StandardOpenOption.WRITE)) {
            // Drop the JPEG end-of-image marker or truncate PNG after its header.
            channel.truncate(end < 0 ? channel.size() + end : end);
        }

        CoverResult result = encoder.encode(request(format), original);

        assertThat(result.status()).isEqualTo(Status.REJECTED);
        assertThat(result.originalWidth()).isEqualTo(600);
        assertThat(result.failureReason()).contains("damaged");
    }

    @Test
    void retriesInsteadOfRejectingWhenTheOutputCannotBeOpened() throws IOException {
        Path original = image("png", 200, 200);
        Files.createDirectory(directory.resolve("150.webp"));

        assertThatThrownBy(() -> encoder.encode(request("png"), original)).isInstanceOf(IOException.class);
    }

    @Test
    void retriesWhenTheEncoderIsKilled() throws IOException {
        Path original = image("jpg", 200, 200);
        Path killed = Files.writeString(directory.resolve("cwebp"), "#!/bin/sh\nkill -KILL $$\n");
        assertThat(killed.toFile().setExecutable(true)).isTrue();

        assertThatThrownBy(() -> new CoverEncoder(killed.toString()).encode(request("jpg"), original))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exit code 137");
    }

    private CoverRequest request(String extension) {
        UUID id = UUID.randomUUID();
        return new CoverRequest(id, "covers/originals/" + id + "." + extension);
    }

    private Path image(String format, int width, int height) throws IOException {
        Path path = directory.resolve("original");
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY), format, path.toFile());
        return path;
    }

    private void assertWebp(String file, int side) throws Exception {
        Process probe = new ProcessBuilder("ffprobe", "-v", "error", "-select_streams", "v:0",
                "-show_entries", "stream=codec_name,width,height", "-of", "csv=p=0",
                directory.resolve(file).toString()).start();
        assertThat(probe.waitFor()).isZero();
        assertThat(new String(probe.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip())
                .isEqualTo("webp," + side + "," + side);
    }

}
