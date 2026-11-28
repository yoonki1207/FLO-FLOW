package io.github.yoonki1207.floflow.common;

import java.util.UUID;

/**
 * Asks the worker to check an uploaded file. The message carries where the file is, not the
 * file itself.
 *
 * @param uploadId the upload this is about
 * @param objectKey the file's key in the storage bucket
 */
public record UploadValidationRequest(UUID uploadId, String objectKey) {
}
