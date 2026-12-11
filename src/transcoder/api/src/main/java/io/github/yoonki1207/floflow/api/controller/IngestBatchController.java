package io.github.yoonki1207.floflow.api.controller;

import io.github.yoonki1207.floflow.api.dto.IngestBatchResponse;
import io.github.yoonki1207.floflow.api.dto.IngestBatchSummaryResponse;
import io.github.yoonki1207.floflow.api.service.IngestBatchService;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Shows the batches distributors uploaded to the ingest bucket. Batches are not created here: a
 * batch starts when its signal file appears in the bucket.
 */
@RestController
@RequestMapping("/api/v1/ingest-batches")
public class IngestBatchController {

    private final IngestBatchService ingestBatchService;

    public IngestBatchController(IngestBatchService ingestBatchService) {
        this.ingestBatchService = ingestBatchService;
    }

    @GetMapping
    public List<IngestBatchSummaryResponse> list() {
        return ingestBatchService.list();
    }

    @GetMapping("/{id}")
    public IngestBatchResponse get(@PathVariable("id") UUID id) {
        return ingestBatchService.get(id);
    }

}
