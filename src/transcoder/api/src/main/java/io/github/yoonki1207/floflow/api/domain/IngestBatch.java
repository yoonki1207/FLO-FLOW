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
 * A batch of releases a distributor uploaded to the ingest bucket. One row in the
 * {@code ingest_batches} table.
 */
@Entity
@Table(name = "ingest_batches")
public class IngestBatch {

    @Id
    private UUID id;

    private UUID distributorId;

    /** The name of the batch's folder, which the distributor chose. */
    private String batchId;

    @Enumerated(EnumType.STRING)
    private IngestBatchStatus status;

    /** Why the batch is REJECTED, or null otherwise. */
    @Column(columnDefinition = "TEXT")
    private String reason;

    /** When the batch's signal file was first reported. */
    private Instant detectedAt;

    /** When the batch last became DONE or REJECTED, or null while it is PROCESSING. */
    private Instant finishedAt;

    /** JPA needs a no-argument constructor to build objects from rows. */
    protected IngestBatch() {
    }

    /** A new batch starts as {@link IngestBatchStatus#PROCESSING}. */
    public IngestBatch(UUID id, UUID distributorId, String batchId, Instant detectedAt) {
        this.id = id;
        this.distributorId = distributorId;
        this.batchId = batchId;
        this.status = IngestBatchStatus.PROCESSING;
        this.detectedAt = detectedAt;
    }

    /** Releases of the batch wait to be looked at, for the first time or again. */
    public void process() {
        this.status = IngestBatchStatus.PROCESSING;
        this.reason = null;
        this.finishedAt = null;
    }

    /** No release of the batch waits any more. */
    public void finish(Instant finishedAt) {
        this.status = IngestBatchStatus.DONE;
        this.finishedAt = finishedAt;
    }

    /** The signal file could not be used. */
    public void reject(String reason, Instant finishedAt) {
        this.status = IngestBatchStatus.REJECTED;
        this.reason = reason;
        this.finishedAt = finishedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getDistributorId() {
        return distributorId;
    }

    public String getBatchId() {
        return batchId;
    }

    public IngestBatchStatus getStatus() {
        return status;
    }

    public String getReason() {
        return reason;
    }

    public Instant getDetectedAt() {
        return detectedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

}
