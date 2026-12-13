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

/** Checks the image header before cwebp is allowed to decode the full image. */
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

        for (int size : SIZES) {
            if (!resize(original, original.resolveSibling(size + ".webp"), Math.min(width, size))) {
                return new CoverResult(request.coverId(), Status.REJECTED, width, height,
                        "The cover image is damaged or unreadable.");
            }
        }
        return new CoverResult(request.coverId(), Status.SUCCEEDED, width, height, null);
    }

    private boolean resize(Path original, Path output, int side) throws IOException {
        String pixels = Integer.toString(side);
        // Open the output in Java. Otherwise cwebp returns the same exit code for a file it
        // cannot create (retryable) and an image it cannot decode (rejected).
        Process process = new ProcessBuilder(cwebp, "-quiet", "-metadata", "none", "-q", "85",
                "-resize", pixels, pixels, original.toString(), "-o", "-")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .redirectOutput(output.toFile())
                .start();

        try {
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("cwebp did not finish within " + TIMEOUT_SECONDS + " seconds");
            }
            return switch (process.exitValue()) {
                case 0 -> true;
                case 1 -> false;
                default -> throw new IllegalStateException("cwebp stopped with exit code " + process.exitValue());
            };
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for cwebp", e);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

}
