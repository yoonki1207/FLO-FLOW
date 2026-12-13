package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.Distributor;
import io.github.yoonki1207.floflow.api.domain.Release;
import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import io.github.yoonki1207.floflow.api.domain.Upload;
import io.github.yoonki1207.floflow.api.domain.UploadStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface UploadRepository extends JpaRepository<Upload, UUID> {

    /** Load the playback periods alongside the uploads, including standalone files. */
    record Details(Upload upload, Release release, Distributor distributor) {
    }

    String UPLOADS_WITH_RELEASES = """
            from Upload u
            left join Track t on t.uploadId = u.id
            left join Release r on r.id = t.releaseId
            left join Distributor d on d.id = r.distributorId
            """;

    @Query("select u, r, d " + UPLOADS_WITH_RELEASES + "order by u.createdAt desc")
    List<Details> findAllDetailsNewestFirst();

    @Query("select u, r, d " + UPLOADS_WITH_RELEASES + "where u.id = :uploadId")
    Optional<Details> findDetails(UUID uploadId);

    /** A standalone upload has no release or distributor. An upload awaiting validation has no job. */
    interface Playback {
        TranscodeJob getJob();

        Release getRelease();

        Distributor getDistributor();
    }

    /** One lookup per HLS request. Pick the newest job even when an older one succeeded. */
    @Query("select j as job, r as release, d as distributor " + UPLOADS_WITH_RELEASES + """
            left join TranscodeJob j on j.uploadId = u.id
            where u.id = :uploadId
            order by j.createdAt desc
            limit 1
            """)
    Optional<Playback> findPlayback(UUID uploadId);

    /**
     * Marks every upload created before the cutoff that is still PENDING as FAILED, in one
     * UPDATE statement. The status check is part of that statement, so an upload whose verdict
     * was recorded in the meantime is left alone.
     *
     * @return how many uploads changed
     */
    @Transactional
    @Modifying
    @Query("""
            update Upload u
            set u.status = io.github.yoonki1207.floflow.api.domain.UploadStatus.FAILED,
                u.failureReason = :reason
            where u.status = io.github.yoonki1207.floflow.api.domain.UploadStatus.PENDING
              and u.createdAt < :cutoff
            """)
    int failPendingCreatedBefore(Instant cutoff, String reason);

    /**
     * Marks one upload FAILED if it is still PENDING, in one UPDATE statement. The status check
     * is part of that statement, so a verdict recorded in the meantime is left alone.
     *
     * @return 1 if the upload changed, 0 if it does not exist or is no longer PENDING
     */
    @Transactional
    @Modifying
    @Query("""
            update Upload u
            set u.status = io.github.yoonki1207.floflow.api.domain.UploadStatus.FAILED,
                u.failureReason = :reason
            where u.id = :id
              and u.status = io.github.yoonki1207.floflow.api.domain.UploadStatus.PENDING
            """)
    int failIfPending(UUID id, String reason);

    /**
     * The uploads with the given status whose validation was last requested before the cutoff.
     * Spring Data writes the query from the method name.
     */
    List<Upload> findByStatusAndValidationRequestedAtBefore(UploadStatus status, Instant cutoff);

    /**
     * Records that an upload's validation was requested again. Only that column changes, so a
     * verdict recorded in the meantime is not overwritten with the older PENDING status.
     */
    @Transactional
    @Modifying
    @Query("update Upload u set u.validationRequestedAt = :requestedAt where u.id = :id")
    int markValidationRequested(UUID id, Instant requestedAt);

    /**
     * Up to 100 uploads with the given status, created before the cutoff, whose original is still
     * stored. Oldest first. Spring Data writes the query from the method name.
     */
    List<Upload> findTop100ByStatusAndCreatedAtBeforeAndOriginalDeletedAtIsNullOrderByCreatedAtAsc(
            UploadStatus status, Instant cutoff);

    /**
     * Records that an upload's original was deleted. Only that column changes, so a status
     * recorded in the meantime is not overwritten with an older one.
     */
    @Transactional
    @Modifying
    @Query("update Upload u set u.originalDeletedAt = :deletedAt where u.id = :id")
    int markOriginalDeleted(UUID id, Instant deletedAt);

}
