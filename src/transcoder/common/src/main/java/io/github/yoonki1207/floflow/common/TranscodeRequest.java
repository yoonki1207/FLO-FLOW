package io.github.yoonki1207.floflow.common;

import java.util.UUID;

/**
 * Asks the transcode-worker to turn an original into HLS. The message carries where the files are
 * read from and written to, not the files themselves.
 *
 * @param jobId the transcode job this run belongs to
 * @param uploadId the upload whose original is transcoded
 * @param originalKey the original's key in the storage bucket
 * @param outputPrefix the key prefix the HLS files are stored under, ending in a slash
 */
public record TranscodeRequest(UUID jobId, UUID uploadId, String originalKey, String outputPrefix) {
}
