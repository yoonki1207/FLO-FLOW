package io.github.yoonki1207.floflow.transcodeworker.service;

import io.github.yoonki1207.floflow.common.TranscodeRequest;
import io.github.yoonki1207.floflow.common.TranscodeResult;
import io.github.yoonki1207.floflow.transcodeworker.config.S3Properties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Runs one transcode job: downloads the original, turns it into HLS, and uploads every file.
 * Running the same job again writes the same keys, so a repeated request does no harm.
 */
@Service
public class TranscodeService {

    private final S3Client s3Client;
    private final String bucket;
    private final HlsTranscoder hlsTranscoder;

    public TranscodeService(S3Client s3Client, S3Properties s3Properties, HlsTranscoder hlsTranscoder) {
        this.s3Client = s3Client;
        this.bucket = s3Properties.bucket();
        this.hlsTranscoder = hlsTranscoder;
    }

    /**
     * @return where the master playlist is stored, once every file is uploaded
     * @throws RuntimeException if any step fails; nothing is reported then
     */
    public TranscodeResult transcode(TranscodeRequest request) {
        Path workDirectory = null;
        try {
            workDirectory = Files.createTempDirectory("transcode-");
            // A fixed name with no extension, so ffmpeg judges the original by content alone.
            Path original = workDirectory.resolve("original");
            Path output = Files.createDirectory(workDirectory.resolve("hls"));

            s3Client.getObject(GetObjectRequest.builder().bucket(bucket).key(request.originalKey()).build(), original);
            hlsTranscoder.transcode(original, output);
            upload(output, request.outputPrefix());

            return new TranscodeResult(request.jobId(), request.outputPrefix() + HlsTranscoder.MASTER_PLAYLIST);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            deleteQuietly(workDirectory);
        }
    }

    /**
     * Uploads every file under the directory, keeping its path below the prefix, which ends in a
     * slash: 128k/index.m3u8 becomes {prefix}128k/index.m3u8.
     */
    private void upload(Path directory, String prefix) throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(directory)) {
            files = walk.filter(Files::isRegularFile).toList();
        }
        for (Path file : files) {
            String key = prefix + directory.relativize(file);
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .contentType(contentType(file))
                    .build();
            s3Client.putObject(request, RequestBody.fromFile(file));
        }
    }

    /**
     * The Content-Type storage serves each file with, so players and CDNs know what they get. Left
     * to itself, the SDK guesses from the extension and stores segments as application/octet-stream
     * and init files as video/mp4.
     */
    static String contentType(Path file) {
        String name = file.getFileName().toString();
        return switch (name.substring(name.lastIndexOf('.') + 1)) {
            case "m3u8" -> "application/vnd.apple.mpegurl";
            // Init files and segments are fragmented MP4 that holds audio only.
            case "mp4", "m4s" -> "audio/mp4";
            default -> throw new IllegalStateException("ffmpeg wrote a file HLS does not use: " + name);
        };
    }

    private static void deleteQuietly(Path directory) {
        if (directory == null) {
            return;
        }
        try {
            FileSystemUtils.deleteRecursively(directory);
        } catch (IOException e) {
            // A leftover temp file is not worth failing the job for.
        }
    }

}
