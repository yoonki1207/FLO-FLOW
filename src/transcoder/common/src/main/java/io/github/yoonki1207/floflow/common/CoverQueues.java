package io.github.yoonki1207.floflow.common;

/** Album artwork has its own queues so a slow image does not block audio validation. */
public final class CoverQueues {

    public static final String REQUESTS = "cover.requests";
    public static final String RESULTS = "cover.results";

    /** The api marks a cover FAILED when the worker exhausts its retries. */
    public static final String REQUESTS_DLQ = REQUESTS + ".dlq";

    /** Results the api could not record after its retries. */
    public static final String RESULTS_DLQ = RESULTS + ".dlq";

    private CoverQueues() {
    }

}
