package io.github.yoonki1207.floflow.common;

import java.util.UUID;

/**
 * The worker reports SUCCEEDED after storing both images or REJECTED for an invalid file.
 * The api handles requests that exhausted their retries as FAILED.
 */
public record CoverResult(UUID coverId, Status status, Integer originalWidth, Integer originalHeight,
                          String failureReason) {

    public enum Status {
        SUCCEEDED, REJECTED, FAILED
    }

}
