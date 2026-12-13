package io.github.yoonki1207.floflow.api.controller;

import io.github.yoonki1207.floflow.api.service.CoverService;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CoverController {

    private final CoverService covers;

    public CoverController(CoverService covers) {
        this.covers = covers;
    }

    @GetMapping(path = "/api/v1/releases/{id}/cover", produces = "image/webp")
    public ResponseEntity<byte[]> get(@PathVariable("id") UUID id, @RequestParam("size") int size) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
                .body(covers.image(id, size));
    }

}
