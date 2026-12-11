package io.github.yoonki1207.floflow.api.dto;

import io.github.yoonki1207.floflow.api.domain.IngestBatchStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One uploaded batch with what became of each of its release folders.
 *
 * @param batchId the name of the batch's folder, which the distributor chose
 * @param reason why the batch is REJECTED, or null
 * @param detectedAt when the batch's signal file was first reported
 * @param finishedAt when the batch last became DONE or REJECTED, or null while it is PROCESSING
 * @param releases one result per release folder, by folder name
 */
public record IngestBatchResponse(
        UUID id, UUID distributorId, String distributorName, String batchId, IngestBatchStatus status,
        String reason, Instant detectedAt, Instant finishedAt, List<BatchAck.ReleaseResult> releases) {
}
