package io.github.yoonki1207.floflow.worker.service;

import io.github.yoonki1207.floflow.common.CoverRequest;
import io.github.yoonki1207.floflow.common.CoverResult;
import io.github.yoonki1207.floflow.common.CoverResult.Status;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.imageio.IIOException;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.FileImageInputStream;
import org.springframework.stereotype.Component;

/** Validates the original, applies its EXIF orientation once and writes both WebPs. */
@Component
public class CoverEncoder {

    static final List<Integer> SIZES = List.of(CoverRequest.THUMBNAIL_SIZE, CoverRequest.MEDIUM_SIZE);
    private static final int MAX_SIDE = 4096;
    private static final int TIMEOUT_SECONDS = 30;

    private final String cwebp;

    public CoverEncoder() {
        this("cwebp");
    }

    CoverEncoder(String cwebp) {
        this.cwebp = cwebp;
    }

    CoverResult encode(CoverRequest request, Path original) throws IOException {
        // The api normalizes the key extension. Selecting that specific reader also checks that
        // the bytes match it. Reading just the dimensions avoids allocating a raster in the JVM.
        String format = request.originalKey().endsWith(".png") ? "PNG" : "JPEG";
        ImageReader reader = ImageIO.getImageReadersByFormatName(format).next();
        int width;
        int height;
        try (var input = new FileImageInputStream(original.toFile())) {
            reader.setInput(input, true, true);
            width = reader.getWidth(0);
            height = reader.getHeight(0);
        } catch (IIOException | EOFException e) {
            return new CoverResult(request.coverId(), Status.REJECTED, null, null,
                    "The cover could not be read as a " + format + " image.");
        } finally {
            reader.dispose();
        }

        if (width != height || width < 1 || width > MAX_SIDE) {
            return new CoverResult(request.coverId(), Status.REJECTED, width, height,
                    "The cover must be square and at most 4096 × 4096 pixels.");
        }

        // FFmpeg can repair a missing JPEG or PNG end marker. Have cwebp decode the original
        // first, keeping the discarded encode as small as possible.
        int validation = run(new ProcessBuilder(cwebp, "-quiet", "-resize", "1", "1", original.toString())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD));
        if (validation == 1) {
            return new CoverResult(request.coverId(), Status.REJECTED, width, height,
                    "The cover image is damaged or unreadable.");
        }
        checkExit(cwebp, validation);

        Path normalized = original.resolveSibling("normalized.png");
        normalize(original, normalized, format, Math.min(width, CoverRequest.MEDIUM_SIZE));
        for (int size : SIZES) {
            resize(normalized, original.resolveSibling(size + ".webp"), Math.min(width, size));
        }
        return new CoverResult(request.coverId(), Status.SUCCEEDED, width, height, null);
    }

    private void normalize(Path original, Path output, String format, int side) throws IOException {
        // FFmpeg autorotates (including reflections) before scaling. Decode only the checked
        // image format and keep the temporary PNG no larger than the largest requested size.
        String demuxer = format.equals("PNG") ? "png_pipe" : "mjpeg";
        ProcessBuilder command = new ProcessBuilder("ffmpeg", "-nostdin", "-v", "error",
                "-protocol_whitelist", "file", "-xerror", "-err_detect", "explode",
                "-f", demuxer, "-i", original.toString(), "-map", "0:v:0", "-frames:v", "1",
                "-map_metadata", "-1", "-vf", "scale=" + side + ":" + side,
                "-c:v", "png", "-threads", "1", "-f", "image2pipe", "pipe:1");
        checkExit("ffmpeg", run(command.redirectOutput(output.toFile())));
    }

    private void resize(Path normalized, Path output, int side) throws IOException {
        String pixels = Integer.toString(side);
        ProcessBuilder command = new ProcessBuilder(cwebp, "-quiet", "-metadata", "none", "-q", "85",
                "-resize", pixels, pixels, normalized.toString(), "-o", "-");
        checkExit(cwebp, run(command.redirectOutput(output.toFile())));
    }

    // After the original passes validation, failures belong to the worker and should retry.
    private static void checkExit(String tool, int exitCode) {
        if (exitCode != 0) {
            throw new IllegalStateException(tool + " stopped with exit code " + exitCode);
        }
    }

    private static int run(ProcessBuilder command) throws IOException {
        String tool = command.command().getFirst();
        Process process = command.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException(tool + " did not finish within " + TIMEOUT_SECONDS + " seconds");
            }
            return process.exitValue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for " + tool, e);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

}
