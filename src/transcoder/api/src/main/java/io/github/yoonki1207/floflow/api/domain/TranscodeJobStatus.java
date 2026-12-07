package io.github.yoonki1207.floflow.api.domain;

/**
 * Where a transcode job stands.
 */
public enum TranscodeJobStatus {

    /** Recorded, and its request is on its way to the transcode-worker or waiting in the queue. */
    QUEUED,

    /** Every HLS file is stored, and the transcode-worker reported where the master playlist is. */
    SUCCEEDED,

    /**
     * The transcode-worker gave up after its retries. A success that arrives later, from another
     * delivery of the same request, still replaces this status.
     */
    FAILED

}
