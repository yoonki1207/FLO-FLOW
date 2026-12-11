package io.github.yoonki1207.floflow.api.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.yoonki1207.floflow.api.domain.IngestBatchReleaseStatus;
import io.github.yoonki1207.floflow.api.domain.IngestBatchStatus;
import io.github.yoonki1207.floflow.api.dto.BatchAck.ReleaseResult;
import io.github.yoonki1207.floflow.api.dto.IngestBatchResponse;
import io.github.yoonki1207.floflow.api.dto.IngestBatchSummaryResponse;
import io.github.yoonki1207.floflow.api.service.IngestBatchService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

/**
 * Checks only the web layer: paths, status codes, and JSON. The service is a stand-in;
 * {@code IngestBatchServiceTests} covers what it does.
 */
@WebMvcTest(IngestBatchController.class)
class IngestBatchControllerTests {

    private static final UUID BATCH_ID = UUID.fromString("cccccccc-0000-0000-0000-000000000003");
    private static final UUID DISTRIBUTOR_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final Instant DETECTED_AT = Instant.parse("2026-12-10T06:30:00Z");

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    IngestBatchService ingestBatchService;

    @Test
    void listsBatchesWithTheirCounts() throws Exception {
        when(ingestBatchService.list()).thenReturn(List.of(new IngestBatchSummaryResponse(
                BATCH_ID, DISTRIBUTOR_ID, "Distributor A", "20261210153000123", IngestBatchStatus.PROCESSING,
                null, DETECTED_AT, null, 2, 5, 1, 0)));

        mockMvc.perform(get("/api/v1/ingest-batches"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(BATCH_ID.toString()))
                .andExpect(jsonPath("$[0].distributorId").value(DISTRIBUTOR_ID.toString()))
                .andExpect(jsonPath("$[0].distributorName").value("Distributor A"))
                .andExpect(jsonPath("$[0].batchId").value("20261210153000123"))
                .andExpect(jsonPath("$[0].status").value("PROCESSING"))
                .andExpect(jsonPath("$[0].reason").isEmpty())
                .andExpect(jsonPath("$[0].detectedAt").value("2026-12-10T06:30:00Z"))
                .andExpect(jsonPath("$[0].finishedAt").isEmpty())
                .andExpect(jsonPath("$[0].pending").value(2))
                .andExpect(jsonPath("$[0].accepted").value(5))
                .andExpect(jsonPath("$[0].rejected").value(1))
                .andExpect(jsonPath("$[0].failed").value(0));
    }

    @Test
    void showsOneBatchWithItsReleases() throws Exception {
        UUID releaseId = UUID.fromString("dddddddd-0000-0000-0000-000000000004");
        when(ingestBatchService.get(BATCH_ID)).thenReturn(new IngestBatchResponse(
                BATCH_ID, DISTRIBUTOR_ID, "Distributor A", "20261210153000123", IngestBatchStatus.DONE, null,
                DETECTED_AT, Instant.parse("2026-12-10T06:31:00Z"), List.of(
                        new ReleaseResult("ALB-2026-001", IngestBatchReleaseStatus.ACCEPTED, releaseId, null),
                        new ReleaseResult("ALB-2026-002", IngestBatchReleaseStatus.REJECTED, null,
                                "release.json was not found."))));

        mockMvc.perform(get("/api/v1/ingest-batches/" + BATCH_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(BATCH_ID.toString()))
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.finishedAt").value("2026-12-10T06:31:00Z"))
                .andExpect(jsonPath("$.releases.length()").value(2))
                .andExpect(jsonPath("$.releases[0].folder").value("ALB-2026-001"))
                .andExpect(jsonPath("$.releases[0].status").value("ACCEPTED"))
                .andExpect(jsonPath("$.releases[0].releaseId").value(releaseId.toString()))
                .andExpect(jsonPath("$.releases[0].reason").isEmpty())
                .andExpect(jsonPath("$.releases[1].status").value("REJECTED"))
                .andExpect(jsonPath("$.releases[1].releaseId").isEmpty())
                .andExpect(jsonPath("$.releases[1].reason").value("release.json was not found."));
    }

    @Test
    void anUnknownBatchIsNotFound() throws Exception {
        when(ingestBatchService.get(BATCH_ID)).thenThrow(new ResponseStatusException(
                HttpStatus.NOT_FOUND, "No ingest batch has the id " + BATCH_ID + "."));

        mockMvc.perform(get("/api/v1/ingest-batches/" + BATCH_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No ingest batch has the id " + BATCH_ID + "."));
    }

}
