package io.github.yoonki1207.floflow.api.dto;

import io.github.yoonki1207.floflow.api.domain.IngestBatch;
import io.github.yoonki1207.floflow.api.domain.IngestBatchRelease;
import io.github.yoonki1207.floflow.api.domain.IngestBatchReleaseStatus;
import io.github.yoonki1207.floflow.api.domain.IngestBatchStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A batch's result file, {@code Ack.json}, which the api writes into the batch's folder for the
 * distributor to read. It says what became of each release folder when it was taken in. Whether
 * each track's audio then passed its check is not in it; the release itself shows that.
 *
 * @param batchId the name of the batch's folder
 * @param status DONE, or REJECTED if the signal file could not be used
 * @param reason why the batch is REJECTED, or null
 * @param finishedAt when this result was written
 * @param releases one result per release folder; empty if the batch is REJECTED
 */
public record BatchAck(
        String batchId, IngestBatchStatus status, String reason, Instant finishedAt, List<ReleaseResult> releases) {

    /**
     * @param folder the release folder's name
     * @param releaseId the id of the stored release, or null unless the status is ACCEPTED
     * @param reason why the folder is REJECTED or FAILED, or null
     */
    public record ReleaseResult(String folder, IngestBatchReleaseStatus status, UUID releaseId, String reason) {

        public static ReleaseResult from(IngestBatchRelease release) {
            return new ReleaseResult(
                    release.getFolder(), release.getStatus(), release.getReleaseId(), release.getReason());
        }

    }

    public static BatchAck from(IngestBatch batch, List<IngestBatchRelease> releases) {
        return new BatchAck(
                batch.getBatchId(),
                batch.getStatus(),
                batch.getReason(),
                batch.getFinishedAt(),
                releases.stream().map(ReleaseResult::from).toList());
    }

}
