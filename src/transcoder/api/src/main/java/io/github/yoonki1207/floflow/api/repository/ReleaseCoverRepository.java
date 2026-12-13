package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.ReleaseCover;
import io.github.yoonki1207.floflow.api.domain.ReleaseCover.Status;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface ReleaseCoverRepository extends JpaRepository<ReleaseCover, UUID> {

    Optional<ReleaseCover> findByReleaseId(UUID releaseId);

    /** Results and dead letters arrive on different threads. Only the first can finish the row. */
    @Transactional
    @Modifying
    @Query("""
            update ReleaseCover c
            set c.status = :status, c.originalWidth = :width, c.originalHeight = :height,
                c.thumbnailKey = :thumbnailKey, c.mediumKey = :mediumKey,
                c.failureReason = :reason, c.finishedAt = :finishedAt
            where c.id = :id and c.status = PENDING
            """)
    int finishIfPending(UUID id, Status status, Integer width, Integer height, String thumbnailKey,
            String mediumKey, String reason, Instant finishedAt);

    @Transactional
    @Modifying
    @Query("""
            update ReleaseCover c
            set c.status = FAILED, c.failureReason = 'Cover processing timed out.', c.finishedAt = :now
            where c.status = PENDING and c.createdAt < :cutoff
            """)
    int failPendingCreatedBefore(Instant cutoff, Instant now);

}
