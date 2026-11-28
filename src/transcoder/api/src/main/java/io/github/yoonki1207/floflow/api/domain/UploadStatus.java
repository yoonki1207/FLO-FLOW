package io.github.yoonki1207.floflow.api.domain;

/**
 * Where an upload stands in the worker's check.
 */
public enum UploadStatus {

    /** Stored, and waiting for the worker to check it or being checked. */
    PENDING,

    /** The worker confirmed it is audio the service accepts. */
    READY,

    /** The worker found it is not acceptable audio. */
    REJECTED

}
