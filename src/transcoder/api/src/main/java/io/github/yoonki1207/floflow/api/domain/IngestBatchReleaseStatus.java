package io.github.yoonki1207.floflow.api.domain;

/** Where one release folder of an uploaded batch stands. */
public enum IngestBatchReleaseStatus {

    /** Not looked at yet, or being looked at now. */
    PENDING,

    /** Taken in: the release and its tracks are stored. */
    ACCEPTED,

    /** Refused because of something in the delivery. The distributor has to fix it. */
    REJECTED,

    /** The service could not finish it, through no fault of the delivery. */
    FAILED

}
