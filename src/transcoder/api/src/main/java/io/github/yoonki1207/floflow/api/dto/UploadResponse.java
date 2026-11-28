package io.github.yoonki1207.floflow.api.dto;

import java.util.UUID;

/**
 * @param id the id the server gave this upload
 * @param filename the file name the client sent
 * @param size the file size in bytes
 */
public record UploadResponse(UUID id, String filename, long size) {
}
