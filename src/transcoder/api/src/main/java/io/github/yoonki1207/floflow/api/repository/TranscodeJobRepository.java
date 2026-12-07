package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface TranscodeJobRepository extends JpaRepository<TranscodeJob, UUID> {

    /** The upload's newest job, if it has any. */
    Optional<TranscodeJob> findFirstByUploadIdOrderByCreatedAtDesc(UUID uploadId);

    /** Every job of the given uploads, in one query. */
    List<TranscodeJob> findByUploadIdIn(Collection<UUID> uploadIds);

    /**
     * Marks one job FAILED if it is still QUEUED, in one UPDATE statement. The status check is
     * part of that statement, so a result recorded in the meantime is left alone.
     *
     * @return 1 if the job changed, 0 if it does not exist or is no longer QUEUED
     */
    @Transactional
    @Modifying
    @Query("""
            update TranscodeJob j
            set j.status = io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus.FAILED
            where j.id = :id
              and j.status = io.github.yoonki1207.floflow.api.domain.TranscodeJobStatus.QUEUED
            """)
    int failIfQueued(UUID id);

}
