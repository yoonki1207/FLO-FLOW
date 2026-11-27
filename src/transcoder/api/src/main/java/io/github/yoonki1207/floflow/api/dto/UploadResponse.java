package io.github.yoonki1207.floflow.api.dto;

/**
 * @param filename the file name the client sent
 * @param size the file size in bytes
 */
public record UploadResponse(String filename, long size) {
}
