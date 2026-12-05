package io.github.yoonki1207.floflow.api.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * An original audio file a client uploaded. One row in the {@code uploads} table.
 */
@Entity
@Table(name = "uploads")
public class Upload {

    @Id
    private UUID id;

    private String originalFilename;

    @Enumerated(EnumType.STRING)
    private AudioFormat format;

    private long sizeBytes;

    @Enumerated(EnumType.STRING)
    private UploadStatus status;

    private String failureReason;

    private Instant createdAt;

    /** When the api last asked the worker to check this upload. */
    private Instant validationRequestedAt;

    /** When the original file was deleted from storage, or null while it is still stored. */
    private Instant originalDeletedAt;

    /** JPA needs a no-argument constructor to build objects from rows. */
    protected Upload() {
    }

    /**
     * A new upload starts as {@link UploadStatus#PENDING}. Its first validation request is
     * written in the same transaction as the upload, so it counts as requested when created.
     */
    public Upload(UUID id, String originalFilename, AudioFormat format, long sizeBytes, Instant createdAt) {
        this.id = id;
        this.originalFilename = originalFilename;
        this.format = format;
        this.sizeBytes = sizeBytes;
        this.status = UploadStatus.PENDING;
        this.createdAt = createdAt;
        this.validationRequestedAt = createdAt;
    }

    /** The worker's check passed. */
    public void markReady() {
        this.status = UploadStatus.READY;
        this.failureReason = null;
    }

    /** The worker's check found the file unacceptable, for the given reason. */
    public void reject(String reason) {
        this.status = UploadStatus.REJECTED;
        this.failureReason = reason;
    }

    /** The worker gave up before reaching a verdict, for the given reason. */
    public void fail(String reason) {
        this.status = UploadStatus.FAILED;
        this.failureReason = reason;
    }

    public UUID getId() {
        return id;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public AudioFormat getFormat() {
        return format;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public UploadStatus getStatus() {
        return status;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getValidationRequestedAt() {
        return validationRequestedAt;
    }

    public Instant getOriginalDeletedAt() {
        return originalDeletedAt;
    }

}
