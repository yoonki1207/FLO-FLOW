package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.Upload;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface UploadRepository extends JpaRepository<Upload, UUID> {

    /** All uploads, newest first. Spring Data writes the query from the method name. */
    List<Upload> findAllByOrderByCreatedAtDesc();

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

}
