package io.github.yoonki1207.floflow.api.controller;

import io.github.yoonki1207.floflow.api.dto.ReleaseDelivery;
import io.github.yoonki1207.floflow.api.dto.ReleaseResponse;
import io.github.yoonki1207.floflow.api.service.ReleaseService;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
public class ReleaseController {

    private final ReleaseService releaseService;

    public ReleaseController(ReleaseService releaseService) {
        this.releaseService = releaseService;
    }

    /**
     * One release in one multipart request: a {@code metadata} part holding the JSON description,
     * and one {@code files} part per track and optional cover. {@code @RequestPart} reads the metadata part as
     * JSON, which is why that part must say {@code Content-Type: application/json}.
     */
    @PostMapping(path = "/distributors/{distributorId}/releases", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ReleaseResponse deliver(@PathVariable("distributorId") UUID distributorId,
            @RequestPart("metadata") ReleaseDelivery metadata,
            @RequestPart("files") List<MultipartFile> files) {
        return releaseService.deliver(distributorId, metadata, files);
    }

    @GetMapping("/releases/{id}")
    public ReleaseResponse get(@PathVariable("id") UUID id) {
        return releaseService.get(id);
    }

}
