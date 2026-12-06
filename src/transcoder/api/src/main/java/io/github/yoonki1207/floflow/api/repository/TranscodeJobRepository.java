package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.TranscodeJob;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TranscodeJobRepository extends JpaRepository<TranscodeJob, UUID> {

    /** The upload's newest job, if it has any. */
    Optional<TranscodeJob> findFirstByUploadIdOrderByCreatedAtDesc(UUID uploadId);

    /** Every job of the given uploads, in one query. */
    List<TranscodeJob> findByUploadIdIn(Collection<UUID> uploadIds);

}
