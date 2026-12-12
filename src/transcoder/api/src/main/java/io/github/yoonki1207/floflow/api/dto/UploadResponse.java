package io.github.yoonki1207.floflow.api.dto;

import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * @param id the id the server gave this upload
 * @param filename the file name the client sent
 * @param size the file size in bytes
 * @param status where the upload stands in the worker's check
 * @param failureReason why the upload was rejected, or null unless the status is REJECTED
 * @param createdAt when the upload was stored
 * @param transcode the upload's newest transcode job, or null until the upload has one
 * @param playable whether the upload can be streamed at the time of this read
 */
public record UploadResponse(
        UUID id, String filename, long size, UploadStatus status, String failureReason, Instant createdAt,
        TranscodeJobResponse transcode, boolean playable) {

    /**
     * @param latestJob the upload's newest transcode job, or null if it has none
     */
    public static UploadResponse from(Upload upload, TranscodeJob latestJob, boolean playable) {
        return new UploadResponse(
                upload.getId(),
                upload.getOriginalFilename(),
                upload.getSizeBytes(),
                upload.getStatus(),
                upload.getFailureReason(),
                upload.getCreatedAt(),
                latestJob == null ? null : TranscodeJobResponse.from(latestJob), playable);
    }

}
