package io.github.yoonki1207.floflow.api.dto;

import io.github.yoonki1207.floflow.api.domain.Distributor;
import java.time.Instant;
import java.util.UUID;

/**
 * @param id the id the server gave this distributor; deliveries are sent under it
 * @param contractEndsAt when the supply contract ends, or null if it has no fixed end
 * @param createdAt when the distributor was registered
 */
public record DistributorResponse(
        UUID id, String name, Instant contractStartsAt, Instant contractEndsAt, Instant createdAt) {

    public static DistributorResponse from(Distributor distributor) {
        return new DistributorResponse(
                distributor.getId(),
                distributor.getName(),
                distributor.getContractStartsAt(),
                distributor.getContractEndsAt(),
                distributor.getCreatedAt());
    }

}
