package io.github.yoonki1207.floflow.api.controller;

import io.github.yoonki1207.floflow.api.service.PlaybackService;
import io.github.yoonki1207.floflow.api.service.PlaybackService.HlsFile;
import java.util.UUID;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Keep the worker's directory layout so the player can follow relative URLs in both playlists. */
@RestController
@RequestMapping("/api/v1/uploads/{id}/playback")
public class PlaybackController {

    private final PlaybackService playbackService;

    public PlaybackController(PlaybackService playbackService) {
        this.playbackService = playbackService;
    }

    @GetMapping("/master.m3u8")
    public ResponseEntity<ByteArrayResource> master(@PathVariable("id") UUID id) {
        return response(playbackService.read(id, "master.m3u8"));
    }

    @GetMapping("/{bitrate:64k|128k|256k}/{file:index\\.m3u8|init_\\d+\\.mp4|segment_\\d+\\.m4s}")
    public ResponseEntity<ByteArrayResource> rendition(@PathVariable("id") UUID id,
            @PathVariable("bitrate") String bitrate, @PathVariable("file") String file) {
        return response(playbackService.read(id, bitrate + "/" + file));
    }

    private static ResponseEntity<ByteArrayResource> response(HlsFile file) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(new ByteArrayResource(file.bytes()));
    }

}
