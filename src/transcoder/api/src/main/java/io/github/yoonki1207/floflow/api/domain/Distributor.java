package io.github.yoonki1207.floflow.api.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A company that delivers releases to the service under a supply contract. One row in the
 * {@code distributors} table.
 */
@Entity
@Table(name = "distributors")
public class Distributor {

    @Id
    private UUID id;

    private String name;

    private Instant contractStartsAt;

    /** When the supply contract ends, or null if it has no fixed end. */
    private Instant contractEndsAt;

    private Instant createdAt;

    /** JPA needs a no-argument constructor to build objects from rows. */
    protected Distributor() {
    }

    public Distributor(UUID id, String name, Instant contractStartsAt, Instant contractEndsAt, Instant createdAt) {
        this.id = id;
        this.name = name;
        this.contractStartsAt = contractStartsAt;
        this.contractEndsAt = contractEndsAt;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Instant getContractStartsAt() {
        return contractStartsAt;
    }

    public Instant getContractEndsAt() {
        return contractEndsAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

}
