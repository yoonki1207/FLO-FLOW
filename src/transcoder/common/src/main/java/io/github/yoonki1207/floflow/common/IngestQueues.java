package io.github.yoonki1207.floflow.common;

/**
 * Names used to take in the batches distributors upload to storage. Only the api uses them: it
 * hears from the storage that a batch is complete, and then sends itself one request per release.
 */
public final class IngestQueues {

    /**
     * Storage to api: a batch's signal file was uploaded. This is both the exchange the storage
     * publishes to and the queue bound to it. The storage cannot publish straight to a queue, so
     * this is the one exchange with a name in the project.
     */
    public static final String BUCKET_EVENTS = "ingest.bucket.events";

    /**
     * Events the api could not act on after its retries, kept for a person to inspect. Uploading
     * the signal file again sends a new event.
     */
    public static final String BUCKET_EVENTS_DLQ = BUCKET_EVENTS + ".dlq";

    /** api to api: take in this one release of a batch. Carries {@link IngestReleaseRequest}. */
    public static final String RELEASE_REQUESTS = "ingest.release.requests";

    /**
     * Requests the api gave up on after its retries. RabbitMQ moves them here instead of dropping
     * them, and the api marks their releases FAILED.
     */
    public static final String RELEASE_REQUESTS_DLQ = RELEASE_REQUESTS + ".dlq";

    private IngestQueues() {
    }

}
