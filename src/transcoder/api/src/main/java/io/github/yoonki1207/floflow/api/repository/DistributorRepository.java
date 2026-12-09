package io.github.yoonki1207.floflow.api.repository;

import io.github.yoonki1207.floflow.api.domain.Distributor;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DistributorRepository extends JpaRepository<Distributor, UUID> {

    /** Whether a distributor already has this name. Spring Data writes the query from the method name. */
    boolean existsByName(String name);

}
