package io.github.yoonki1207.floflow.api.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * One release folder of an uploaded batch, as the batch's signal file lists it. One row in the
 * {@code ingest_batch_releases} table.
 */
@Entity
@Table(name = "ingest_batch_releases")
public class IngestBatchRelease {

    @Id
    private UUID id;

    private UUID ingestBatchId;

    /** The folder's name inside the batch's folder. */
    private String folder;

    @Enumerated(EnumType.STRING)
    private IngestBatchReleaseStatus status;

    /** The release the folder became, or null unless the status is ACCEPTED. */
    private UUID releaseId;

    /** Why the folder is REJECTED or FAILED, or null otherwise. */
    @Column(columnDefinition = "TEXT")
    private String reason;

    /** When the folder last left PENDING, or null while it is PENDING. */
    private Instant finishedAt;

    /** JPA needs a no-argument constructor to build objects from rows. */
    protected IngestBatchRelease() {
    }

    /** A new folder starts as {@link IngestBatchReleaseStatus#PENDING}. */
    public IngestBatchRelease(UUID id, UUID ingestBatchId, String folder) {
        this.id = id;
        this.ingestBatchId = ingestBatchId;
        this.folder = folder;
        this.status = IngestBatchReleaseStatus.PENDING;
    }

    /** The folder was taken in as the given release. */
    public void accept(UUID releaseId, Instant finishedAt) {
        this.status = IngestBatchReleaseStatus.ACCEPTED;
        this.releaseId = releaseId;
        this.reason = null;
        this.finishedAt = finishedAt;
    }

    /** The folder was refused because of something in the delivery. */
    public void reject(String reason, Instant finishedAt) {
        this.status = IngestBatchReleaseStatus.REJECTED;
        this.reason = reason;
        this.finishedAt = finishedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getIngestBatchId() {
        return ingestBatchId;
    }

    public String getFolder() {
        return folder;
    }

    public IngestBatchReleaseStatus getStatus() {
        return status;
    }

    public UUID getReleaseId() {
        return releaseId;
    }

    public String getReason() {
        return reason;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

}
