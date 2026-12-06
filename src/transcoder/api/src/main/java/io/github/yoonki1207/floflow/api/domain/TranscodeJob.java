package io.github.yoonki1207.floflow.api.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * One transcoding run of an upload. One row in the {@code transcode_jobs} table.
 */
@Entity
@Table(name = "transcode_jobs")
public class TranscodeJob {

    @Id
    private UUID id;

    /** The upload whose original this job transcodes. */
    private UUID uploadId;

    @Enumerated(EnumType.STRING)
    private TranscodeJobStatus status;

    private Instant createdAt;

    /** Where the master playlist is stored, or null until the job is SUCCEEDED. */
    private String masterPlaylistKey;

    /** JPA needs a no-argument constructor to build objects from rows. */
    protected TranscodeJob() {
    }

    /** A new job starts as {@link TranscodeJobStatus#QUEUED}. */
    public TranscodeJob(UUID id, UUID uploadId, Instant createdAt) {
        this.id = id;
        this.uploadId = uploadId;
        this.status = TranscodeJobStatus.QUEUED;
        this.createdAt = createdAt;
    }

    /** The transcode-worker stored every file; the master playlist is at the given key. */
    public void succeed(String masterPlaylistKey) {
        this.status = TranscodeJobStatus.SUCCEEDED;
        this.masterPlaylistKey = masterPlaylistKey;
    }

    /** The transcode-worker gave up on this job. */
    public void fail() {
        this.status = TranscodeJobStatus.FAILED;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUploadId() {
        return uploadId;
    }

    public TranscodeJobStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getMasterPlaylistKey() {
        return masterPlaylistKey;
    }

}
