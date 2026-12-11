package io.github.yoonki1207.floflow.common;

import java.util.UUID;

/**
 * Asks the api to take in one release of an uploaded batch. The message carries only which one;
 * where its files are is in the database.
 *
 * @param batchReleaseId the row of the batch's release folder this is about
 */
public record IngestReleaseRequest(UUID batchReleaseId) {
}
