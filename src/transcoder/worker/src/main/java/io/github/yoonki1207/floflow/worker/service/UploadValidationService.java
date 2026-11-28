package io.github.yoonki1207.floflow.worker.service;

import io.github.yoonki1207.floflow.common.UploadValidationRequest;
import io.github.yoonki1207.floflow.common.UploadValidationResult;
import io.github.yoonki1207.floflow.worker.config.S3Properties;
import io.github.yoonki1207.floflow.worker.service.AudioProbe.ProbedAudio;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

@Service
public class UploadValidationService {

    private final S3Client s3Client;
    private final String bucket;
    private final AudioProbe audioProbe;

    public UploadValidationService(S3Client s3Client, S3Properties s3Properties, AudioProbe audioProbe) {
        this.s3Client = s3Client;
        this.bucket = s3Properties.bucket();
        this.audioProbe = audioProbe;
    }

    /**
     * Downloads the stored file, asks ffprobe what it contains, and decides whether it is
     * acceptable: PCM audio in a WAV file, or FLAC audio in a FLAC file.
     */
    public UploadValidationResult validate(UploadValidationRequest request) {
        Optional<ProbedAudio> probed = probeStoredFile(request.objectKey());
        return verdict(request.uploadId(), request.objectKey(), probed);
    }

    private Optional<ProbedAudio> probeStoredFile(String objectKey) {
        Path directory = null;
        try {
            // The file gets a fixed name with no extension, so ffprobe judges it by content alone.
            directory = Files.createTempDirectory("upload-validation-");
            Path file = directory.resolve("original");

            GetObjectRequest request = GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .build();
            s3Client.getObject(request, file);

            return audioProbe.probe(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            deleteQuietly(directory);
        }
    }

    static UploadValidationResult verdict(UUID uploadId, String objectKey, Optional<ProbedAudio> probed) {
        if (probed.isEmpty()) {
            return UploadValidationResult.invalid(uploadId, "The file could not be read as audio.");
        }

        ProbedAudio audio = probed.get();
        if (audio.codecName() == null) {
            return UploadValidationResult.invalid(uploadId, "The file has no audio stream.");
        }

        boolean accepted;
        String expected;
        if (objectKey.endsWith(".wav")) {
            // WAV is a container. Only uncompressed PCM is a lossless original.
            accepted = "wav".equals(audio.formatName()) && audio.codecName().startsWith("pcm_");
            expected = "PCM audio in a WAV file";
        } else if (objectKey.endsWith(".flac")) {
            accepted = "flac".equals(audio.formatName()) && "flac".equals(audio.codecName());
            expected = "FLAC audio in a FLAC file";
        } else {
            return UploadValidationResult.invalid(uploadId, "Only .wav and .flac files are accepted.");
        }

        if (!accepted) {
            return UploadValidationResult.invalid(uploadId, "Expected " + expected + ", but found "
                    + audio.codecName() + " audio in a " + audio.formatName() + " file.");
        }
        return UploadValidationResult.valid(uploadId);
    }

    private static void deleteQuietly(Path directory) {
        if (directory == null) {
            return;
        }
        try {
            FileSystemUtils.deleteRecursively(directory);
        } catch (IOException e) {
            // A leftover temp file is not worth failing the check for.
        }
    }

}
