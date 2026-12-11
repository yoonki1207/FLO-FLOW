package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.IngestBatch;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IngestBatchRepository extends JpaRepository<IngestBatch, UUID> {

    /** The distributor's batch with this folder name, if it was reported before. */
    Optional<IngestBatch> findByDistributorIdAndBatchId(UUID distributorId, String batchId);

    /** Every batch, the one reported last first. Spring Data writes the query from the method name. */
    List<IngestBatch> findAllByOrderByDetectedAtDesc();

}
