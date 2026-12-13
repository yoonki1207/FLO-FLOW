package io.github.yoonki1207.floflow.common;

import java.util.UUID;

/** Asks the worker to make both WebP variants of one stored album cover. */
public record CoverRequest(UUID coverId, String originalKey) {

    public static final long MAX_BYTES = 10L * 1024 * 1024;
    public static final int THUMBNAIL_SIZE = 150;
    public static final int MEDIUM_SIZE = 500;
    public static final String PROCESSED_PREFIX = "covers/processed/";

    /** Retrying a request overwrites the same two objects. */
    public static String processedKey(UUID coverId, int size) {
        return PROCESSED_PREFIX + coverId + "/" + size + ".webp";
    }

}
