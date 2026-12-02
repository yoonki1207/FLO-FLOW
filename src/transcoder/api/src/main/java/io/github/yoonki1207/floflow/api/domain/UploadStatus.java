package io.github.yoonki1207.floflow.api.domain;

/**
 * Where an upload stands in the worker's check.
 */
public enum UploadStatus {

    /** Stored, and waiting for the worker to check it or being checked. */
    PENDING,

    /** The worker confirmed it is audio the service accepts. */
    READY,

    /** The worker found it is not acceptable audio. The file is the problem. */
    REJECTED,

    /**
     * No verdict was reached: the worker gave up, for example because storage was unreachable,
     * or no verdict arrived before the deadline. The system is the problem; the file itself may
     * be fine. A verdict that arrives later still replaces this status.
     */
    FAILED

}
