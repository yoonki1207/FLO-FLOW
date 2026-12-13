package io.github.yoonki1207.floflow.worker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.yoonki1207.floflow.common.CoverRequest;
import io.github.yoonki1207.floflow.common.CoverResult;
import io.github.yoonki1207.floflow.common.CoverResult.Status;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HexFormat;
import java.util.UUID;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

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
    @CsvSource({"1, ABCD", "2, BADC", "3, DCBA", "4, CDAB", "5, ACBD", "6, CADB", "7, DBCA", "8, BDAC"})
    void appliesExifOrientationToBothWebps(int orientation, String expected) throws Exception {
        for (String format : new String[] {"jpg", "png"}) {
            Path original = orientedImage(format, orientation);
            CoverResult result = encoder.encode(request(format), original);

            assertThat(result.status()).isEqualTo(Status.SUCCEEDED);
            for (int size : CoverEncoder.SIZES) {
                assertThat(quadrants(size)).as("%s orientation %d at %dpx", format, orientation, size)
                        .isEqualTo(expected);
            }
        }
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
    @CsvSource({"png, 48", "png, -12", "jpg, -2"})
    void rejectsTruncatedImagesWithValidHeaders(String format, int end) throws IOException {
        Path original = image(format, 600, 600);
        try (var channel = Files.newByteChannel(original, StandardOpenOption.WRITE)) {
            // Drop the end marker (JPEG EOI or PNG IEND) or truncate PNG after its header.
            channel.truncate(end < 0 ? channel.size() + end : end);
        }

        CoverResult result = encoder.encode(request(format), original);

        assertThat(result.status()).isEqualTo(Status.REJECTED);
        assertThat(result.originalWidth()).isEqualTo(600);
        assertThat(result.failureReason()).contains("damaged");
        assertThat(directory.resolve("normalized.png")).doesNotExist();
    }

    @ParameterizedTest
    @ValueSource(strings = {"normalized.png", "150.webp"})
    void retriesInsteadOfRejectingWhenTheOutputCannotBeOpened(String output) throws IOException {
        Path original = image("png", 200, 200);
        Files.createDirectory(directory.resolve(output));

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

    // Four shades from black to white, labelled A to D in reading order.
    private Path orientedImage(String format, int orientation) throws IOException {
        BufferedImage image = new BufferedImage(600, 600, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 600; y++) {
            for (int x = 0; x < 600; x++) {
                image.setRGB(x, y, (2 * (y / 300) + x / 300) * 0x555555);
            }
        }
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(image, format, bytes);
        byte[] data = bytes.toByteArray();
        // Little-endian TIFF with a single SHORT tag (Orientation, 0x0112).
        byte[] exif = HexFormat.of().parseHex("49492a0008000000010012010300010000000100000000000000");
        exif[18] = (byte) orientation;
        Path path = directory.resolve("original");
        try (var out = new DataOutputStream(Files.newOutputStream(path))) {
            if (format.equals("jpg")) {
                out.write(data, 0, 2); // APP1 after SOI
                out.writeShort(0xffe1);
                out.writeShort(8 + exif.length);
                out.writeBytes("Exif\0\0");
                out.write(exif);
                out.write(data, 2, data.length - 2);
            } else {
                out.write(data, 0, 33); // eXIf after IHDR
                out.writeInt(exif.length);
                out.writeBytes("eXIf");
                out.write(exif);
                CRC32 crc = new CRC32();
                crc.update("eXIf".getBytes(StandardCharsets.US_ASCII));
                crc.update(exif);
                out.writeInt((int) crc.getValue());
                out.write(data, 33, data.length - 33);
            }
        }
        return path;
    }

    private String quadrants(int size) throws Exception {
        // Disable autorotation so a retained tag cannot mask incorrectly oriented pixels.
        Process decoder = new ProcessBuilder("ffmpeg", "-v", "error", "-nostdin", "-noautorotate",
                "-i", directory.resolve(size + ".webp").toString(), "-pix_fmt", "gray", "-f", "rawvideo", "-")
                .start();
        byte[] pixels = decoder.getInputStream().readAllBytes();
        assertThat(decoder.waitFor()).isZero();
        assertThat(pixels).hasSize(size * size);
        StringBuilder order = new StringBuilder();
        for (int y : new int[] {size / 4, 3 * size / 4}) {
            for (int x : new int[] {size / 4, 3 * size / 4}) {
                int shade = Byte.toUnsignedInt(pixels[y * size + x]);
                order.append((char) ('A' + Math.round(shade / 85f)));
            }
        }
        return order.toString();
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
