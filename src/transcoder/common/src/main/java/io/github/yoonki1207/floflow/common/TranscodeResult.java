package io.github.yoonki1207.floflow.common;

import java.util.UUID;

/**
 * Tells the api that a transcode job finished and every HLS file is stored. A job that fails
 * sends no result; its request goes to the dead-letter queue instead.
 *
 * @param jobId the transcode job this is about
 * @param masterPlaylistKey the master playlist's key in the storage bucket, which a player opens
 *                          first
 */
public record TranscodeResult(UUID jobId, String masterPlaylistKey) {
}
