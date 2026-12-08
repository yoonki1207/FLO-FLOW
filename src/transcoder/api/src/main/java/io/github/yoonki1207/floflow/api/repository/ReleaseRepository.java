package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.Release;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReleaseRepository extends JpaRepository<Release, UUID> {

    /**
     * Whether this distributor already delivered a release under this id of its own. Spring Data
     * writes the query from the method name.
     */
    boolean existsByDistributorIdAndDistributorReleaseId(UUID distributorId, String distributorReleaseId);

}
