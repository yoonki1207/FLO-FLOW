package io.github.yoonki1207.floflow.api.dto;

import io.github.yoonki1207.floflow.api.domain.IngestBatchStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * One uploaded batch in the list of batches.
 *
 * @param batchId the name of the batch's folder, which the distributor chose
 * @param reason why the batch is REJECTED, or null
 * @param detectedAt when the batch's signal file was first reported
 * @param finishedAt when the batch last became DONE or REJECTED, or null while it is PROCESSING
 * @param pending how many of its release folders still wait
 * @param accepted how many were taken in
 * @param rejected how many were refused because of something in the delivery
 * @param failed how many the service could not finish
 */
public record IngestBatchSummaryResponse(
        UUID id, UUID distributorId, String distributorName, String batchId, IngestBatchStatus status,
        String reason, Instant detectedAt, Instant finishedAt, long pending, long accepted, long rejected,
        long failed) {
}
