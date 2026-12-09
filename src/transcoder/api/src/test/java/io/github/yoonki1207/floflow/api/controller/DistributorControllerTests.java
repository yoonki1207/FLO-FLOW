package io.github.yoonki1207.floflow.api.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.yoonki1207.floflow.api.dto.DistributorRequest;
import io.github.yoonki1207.floflow.api.dto.DistributorResponse;
import io.github.yoonki1207.floflow.api.service.DistributorService;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

/**
 * Checks only the web layer: status codes and JSON. The service is a stand-in, so nothing here
 * checks or saves a distributor. {@code DistributorServiceTests} covers that.
 */
@WebMvcTest(DistributorController.class)
class DistributorControllerTests {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    DistributorService distributorService;

    @Test
    void readsTheRequestAndReturnsTheRegisteredDistributor() throws Exception {
        UUID id = UUID.randomUUID();
        // The start has an offset of +09:00, so it is 15:00 the day before in UTC.
        DistributorRequest expected = new DistributorRequest(
                "Distributor A", Instant.parse("2025-12-31T15:00:00Z"), null);
        when(distributorService.register(expected)).thenReturn(new DistributorResponse(
                id, "Distributor A", expected.contractStartsAt(), null, Instant.parse("2026-01-02T03:04:05Z")));

        mockMvc.perform(post("/api/v1/distributors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Distributor A", "contractStartsAt": "2026-01-01T00:00:00+09:00"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.name").value("Distributor A"))
                .andExpect(jsonPath("$.contractStartsAt").value("2025-12-31T15:00:00Z"))
                .andExpect(jsonPath("$.contractEndsAt").isEmpty())
                .andExpect(jsonPath("$.createdAt").value("2026-01-02T03:04:05Z"));
    }

    @Test
    void explainsWhyARegistrationIsRefused() throws Exception {
        when(distributorService.register(any())).thenThrow(
                new ResponseStatusException(HttpStatus.CONFLICT, "A distributor is already named Distributor A."));

        mockMvc.perform(post("/api/v1/distributors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Distributor A", "contractStartsAt": "2026-01-01T00:00:00Z"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("A distributor is already named Distributor A."));
    }

    @Test
    void refusesAFieldItDoesNotKnow() throws Exception {
        // "contractEndAt" for "contractEndsAt". Dropping it would register a contract with no end.
        mockMvc.perform(post("/api/v1/distributors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Distributor A", "contractStartsAt": "2026-01-01T00:00:00Z",
                                 "contractEndAt": "2027-01-01T00:00:00Z"}
                                """))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(distributorService);
    }

}
