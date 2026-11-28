package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.config.S3Properties;
import io.github.yoonki1207.floflow.api.domain.AudioFormat;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.dto.UploadResponse;
import io.github.yoonki1207.floflow.api.repository.UploadRepository;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@Service
public class UploadService {

    private final S3Client s3Client;
    private final String bucket;
    private final UploadRepository uploadRepository;

    public UploadService(S3Client s3Client, S3Properties s3Properties, UploadRepository uploadRepository) {
        this.s3Client = s3Client;
        this.bucket = s3Properties.bucket();
        this.uploadRepository = uploadRepository;
    }

    /**
     * Accepts a WAV or FLAC file, stores it, and records it. The file name must have the right
     * extension, and the content must start with that format's signature.
     */
    public UploadResponse upload(MultipartFile file) {
        AudioFormat format = AudioFormat.fromFilename(file.getOriginalFilename())
                .orElseThrow(() -> badRequest("Only .wav and .flac files are accepted."));

        if (!format.matches(readHeader(file))) {
            throw badRequest("The file content is not a valid " + format + " file.");
        }

        UUID id = UUID.randomUUID();
        // The file goes in first, so a row never points at a file that is not there.
        store(file, originalKey(id, format));
        Upload upload = uploadRepository.save(
                new Upload(id, file.getOriginalFilename(), format, file.getSize(), Instant.now()));

        return UploadResponse.from(upload);
    }

    /** All uploads, newest first. */
    public List<UploadResponse> list() {
        return uploadRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(UploadResponse::from)
                .toList();
    }

    /**
     * Where an original is stored: {@code originals/{id}.{extension}}. The key never contains
     * the client's file name, which could collide or carry unsafe characters.
     */
    static String originalKey(UUID id, AudioFormat format) {
        return "originals/" + id + "." + format.extension();
    }

    private void store(MultipartFile file, String key) {
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .build();

        try (InputStream in = file.getInputStream()) {
            // Streams the file, so even a 1 GB upload is never held in memory.
            s3Client.putObject(request, RequestBody.fromInputStream(in, file.getSize()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] readHeader(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            return in.readNBytes(AudioFormat.HEADER_LENGTH);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

}
