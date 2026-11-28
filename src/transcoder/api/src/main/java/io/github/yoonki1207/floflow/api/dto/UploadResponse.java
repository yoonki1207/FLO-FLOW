package io.github.yoonki1207.floflow.api.dto;

import io.github.yoonki1207.floflow.api.domain.Upload;
import java.time.Instant;
import java.util.UUID;

/**
 * @param id the id the server gave this upload
 * @param filename the file name the client sent
 * @param size the file size in bytes
 * @param createdAt when the upload was stored
 */
public record UploadResponse(UUID id, String filename, long size, Instant createdAt) {

    public static UploadResponse from(Upload upload) {
        return new UploadResponse(
                upload.getId(), upload.getOriginalFilename(), upload.getSizeBytes(), upload.getCreatedAt());
    }

}
