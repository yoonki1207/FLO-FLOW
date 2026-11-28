package io.github.yoonki1207.floflow.common;

import java.util.UUID;

/**
 * The worker's verdict on an uploaded file.
 *
 * @param uploadId the upload this is about
 * @param valid whether the file is audio the service accepts
 * @param reason why the file was rejected, or null when it is valid
 */
public record UploadValidationResult(UUID uploadId, boolean valid, String reason) {

    public static UploadValidationResult valid(UUID uploadId) {
        return new UploadValidationResult(uploadId, true, null);
    }

    public static UploadValidationResult invalid(UUID uploadId, String reason) {
        return new UploadValidationResult(uploadId, false, reason);
    }

}
