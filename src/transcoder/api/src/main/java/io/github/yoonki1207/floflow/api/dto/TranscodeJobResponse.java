package io.github.yoonki1207.floflow.api.dto;

import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus;
import java.util.UUID;

/**
 * @param id the job's id, which is also part of where its files are stored
 * @param status where the job stands
 * @param masterPlaylistKey the master playlist's key in the storage bucket, or null unless the
 *                          status is SUCCEEDED
 */
public record TranscodeJobResponse(UUID id, TranscodeJobStatus status, String masterPlaylistKey) {

    public static TranscodeJobResponse from(TranscodeJob job) {
        return new TranscodeJobResponse(job.getId(), job.getStatus(), job.getMasterPlaylistKey());
    }

}
