package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.IngestBatchRelease;
import io.github.yoonki1207.floflow.api.domain.IngestBatchReleaseStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface IngestBatchReleaseRepository extends JpaRepository<IngestBatchRelease, UUID> {

    /** A batch's release folders, by name. */
    List<IngestBatchRelease> findByIngestBatchIdOrderByFolderAsc(UUID ingestBatchId);

    /** A batch's release folders that have the given status. */
    List<IngestBatchRelease> findByIngestBatchIdAndStatus(UUID ingestBatchId, IngestBatchReleaseStatus status);

    /** Whether any release folder of the batch has the given status. */
    boolean existsByIngestBatchIdAndStatus(UUID ingestBatchId, IngestBatchReleaseStatus status);

    /**
     * How many release folders of each batch have each status.
     *
     * @return one item per batch and status that at least one folder has
     */
    @Query("""
            select r.ingestBatchId as ingestBatchId, r.status as status, count(r) as folders
            from IngestBatchRelease r
            group by r.ingestBatchId, r.status
            """)
    List<StatusCount> countByBatchAndStatus();

    /** One row of {@link #countByBatchAndStatus}. Spring Data fills it from the query's column names. */
    interface StatusCount {

        UUID getIngestBatchId();

        IngestBatchReleaseStatus getStatus();

        long getFolders();

    }

    /**
     * Marks one release folder FAILED if it is still PENDING, in one UPDATE statement. The status
     * check is part of that statement, so a folder that was taken in or refused in the meantime
     * is left alone.
     *
     * @return 1 if the folder changed, 0 if it does not exist or is no longer PENDING
     */
    @Transactional
    @Modifying
    @Query("""
            update IngestBatchRelease r
            set r.status = io.github.yoonki1207.floflow.api.domain.IngestBatchReleaseStatus.FAILED,
                r.reason = :reason,
                r.finishedAt = :finishedAt
            where r.id = :id
              and r.status = io.github.yoonki1207.floflow.api.domain.IngestBatchReleaseStatus.PENDING
            """)
    int failIfPending(UUID id, String reason, Instant finishedAt);

    /**
     * Makes every release folder of the batch that was refused or that failed PENDING again, in
     * one UPDATE statement. Folders that were taken in are left alone.
     *
     * @return how many folders changed
     */
    @Transactional
    @Modifying
    @Query("""
            update IngestBatchRelease r
            set r.status = io.github.yoonki1207.floflow.api.domain.IngestBatchReleaseStatus.PENDING,
                r.reason = null,
                r.finishedAt = null
            where r.ingestBatchId = :ingestBatchId
              and r.status in (io.github.yoonki1207.floflow.api.domain.IngestBatchReleaseStatus.REJECTED,
                               io.github.yoonki1207.floflow.api.domain.IngestBatchReleaseStatus.FAILED)
            """)
    int makeUnacceptedPendingAgain(UUID ingestBatchId);

}
