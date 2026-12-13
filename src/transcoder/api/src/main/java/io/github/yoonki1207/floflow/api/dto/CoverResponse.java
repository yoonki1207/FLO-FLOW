package io.github.yoonki1207.floflow.api.dto;

import io.github.yoonki1207.floflow.api.domain.ReleaseCover;
import io.github.yoonki1207.floflow.common.CoverRequest;

/** URLs are served by the API and become available only after both images have been stored. */
public record CoverResponse(ReleaseCover.Status status, Integer originalWidth, Integer originalHeight,
        String thumbnailUrl, String mediumUrl, String failureReason) {

    public static CoverResponse from(ReleaseCover cover) {
        boolean ready = cover.getStatus() == ReleaseCover.Status.SUCCEEDED;
        String path = "/api/v1/releases/" + cover.getReleaseId() + "/cover?size=";
        return new CoverResponse(cover.getStatus(), cover.getOriginalWidth(), cover.getOriginalHeight(),
                ready ? path + CoverRequest.THUMBNAIL_SIZE : null, ready ? path + CoverRequest.MEDIUM_SIZE : null,
                cover.getFailureReason());
    }

}
