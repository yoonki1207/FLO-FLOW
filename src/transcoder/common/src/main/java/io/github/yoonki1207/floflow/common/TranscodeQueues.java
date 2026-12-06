package io.github.yoonki1207.floflow.common;

/**
 * Names of the queues the api and the transcode-worker talk over. Both apps use these constants,
 * so the names cannot drift apart.
 */
public final class TranscodeQueues {

    /** api to transcode-worker: transcode this original. Carries {@link TranscodeRequest}. */
    public static final String REQUESTS = "transcode.requests";

    /** transcode-worker to api: the HLS files are stored. Carries {@link TranscodeResult}. */
    public static final String RESULTS = "transcode.results";

    /**
     * Requests the transcode-worker gave up on after its retries. RabbitMQ moves them here instead
     * of dropping them, and the api marks their jobs FAILED.
     */
    public static final String REQUESTS_DLQ = REQUESTS + ".dlq";

    /** Results the api could not record after its retries, kept for a person to inspect. */
    public static final String RESULTS_DLQ = RESULTS + ".dlq";

    private TranscodeQueues() {
    }

}
