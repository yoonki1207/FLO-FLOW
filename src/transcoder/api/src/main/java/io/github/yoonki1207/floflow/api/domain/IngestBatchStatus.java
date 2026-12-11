package io.github.yoonki1207.floflow.api.domain;

/** Where an uploaded batch stands. */
public enum IngestBatchStatus {

    /** At least one of its releases still waits to be looked at. */
    PROCESSING,

    /** Every release was looked at, and the result file is written. */
    DONE,

    /** The signal file could not be used, so no release was looked at. */
    REJECTED

}
