package io.github.yoonki1207.floflow.api.service;

import io.github.yoonki1207.floflow.api.domain.Distributor;
import io.github.yoonki1207.floflow.api.dto.DistributorRequest;
import io.github.yoonki1207.floflow.api.dto.DistributorResponse;
import io.github.yoonki1207.floflow.api.repository.DistributorRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DistributorService {

    /** The size of the {@code distributors.name} column. */
    private static final int NAME_MAX_LENGTH = 100;

    private final DistributorRepository distributorRepository;

    public DistributorService(DistributorRepository distributorRepository) {
        this.distributorRepository = distributorRepository;
    }

    /**
     * Registers a distributor, so releases can be delivered under its id.
     *
     * @throws ResponseStatusException with 400 if a value is missing or wrong, or with 409 if a
     *                                 distributor already has the name
     */
    public DistributorResponse register(DistributorRequest request) {
        if (request.name() == null || request.name().isBlank()) {
            throw badRequest("name is required.");
        }
        if (request.name().length() > NAME_MAX_LENGTH) {
            throw badRequest("name must be at most " + NAME_MAX_LENGTH + " characters.");
        }
        if (request.contractStartsAt() == null) {
            throw badRequest("contractStartsAt is required.");
        }
        if (request.contractEndsAt() != null && !request.contractEndsAt().isAfter(request.contractStartsAt())) {
            throw badRequest("contractEndsAt must be after contractStartsAt.");
        }
        if (distributorRepository.existsByName(request.name())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A distributor is already named " + request.name() + ".");
        }

        Distributor saved = distributorRepository.save(new Distributor(
                UUID.randomUUID(), request.name(), request.contractStartsAt(), request.contractEndsAt(), Instant.now()));
        return DistributorResponse.from(saved);
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

}
