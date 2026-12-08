package io.github.yoonki1207.floflow.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.yoonki1207.floflow.api.domain.Distributor;
import io.github.yoonki1207.floflow.api.dto.DistributorRequest;
import io.github.yoonki1207.floflow.api.dto.DistributorResponse;
import io.github.yoonki1207.floflow.api.repository.DistributorRepository;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class DistributorServiceTests {

    private static final Instant STARTS_AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant ENDS_AT = Instant.parse("2027-01-01T00:00:00Z");

    private final DistributorRepository distributorRepository = mock(DistributorRepository.class);
    private final DistributorService service = new DistributorService(distributorRepository);

    @BeforeEach
    void saveReturnsWhatItWasGiven() {
        when(distributorRepository.save(any(Distributor.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void registersADistributorUnderANewId() {
        DistributorResponse response = service.register(new DistributorRequest("Distributor A", STARTS_AT, ENDS_AT));

        ArgumentCaptor<Distributor> saved = ArgumentCaptor.forClass(Distributor.class);
        verify(distributorRepository).save(saved.capture());
        Distributor distributor = saved.getValue();
        assertThat(distributor.getId()).isNotNull();
        assertThat(distributor.getName()).isEqualTo("Distributor A");
        assertThat(distributor.getContractStartsAt()).isEqualTo(STARTS_AT);
        assertThat(distributor.getContractEndsAt()).isEqualTo(ENDS_AT);
        assertThat(distributor.getCreatedAt()).isNotNull();
        assertThat(response).isEqualTo(new DistributorResponse(
                distributor.getId(), "Distributor A", STARTS_AT, ENDS_AT, distributor.getCreatedAt()));
    }

    @Test
    void registersADistributorWhoseContractHasNoFixedEnd() {
        DistributorResponse response = service.register(new DistributorRequest("Distributor A", STARTS_AT, null));

        assertThat(response.contractEndsAt()).isNull();
    }

    @Test
    void answersConflictForANameAlreadyTaken() {
        when(distributorRepository.existsByName("Distributor A")).thenReturn(true);

        assertRefused(new DistributorRequest("Distributor A", STARTS_AT, null),
                HttpStatus.CONFLICT, "A distributor is already named Distributor A.");
    }

    @Test
    void refusesAContractThatEndsBeforeItStarts() {
        assertRefused(new DistributorRequest("Distributor A", STARTS_AT, STARTS_AT.minusSeconds(1)),
                HttpStatus.BAD_REQUEST, "contractEndsAt must be after contractStartsAt.");
    }

    @Test
    void namesTheValueThatIsMissingOrTooLong() {
        assertRefused(new DistributorRequest(" ", STARTS_AT, null), HttpStatus.BAD_REQUEST, "name is required.");
        assertRefused(new DistributorRequest("x".repeat(101), STARTS_AT, null),
                HttpStatus.BAD_REQUEST, "name must be at most 100 characters.");
        assertRefused(new DistributorRequest("Distributor A", null, null),
                HttpStatus.BAD_REQUEST, "contractStartsAt is required.");
    }

    /** A refused request must fail with the given status and reason, and must save nothing. */
    private void assertRefused(DistributorRequest request, HttpStatus status, String reason) {
        assertThatThrownBy(() -> service.register(request))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(status);
                    assertThat(e.getReason()).isEqualTo(reason);
                });
        verify(distributorRepository, never()).save(any());
    }

}
