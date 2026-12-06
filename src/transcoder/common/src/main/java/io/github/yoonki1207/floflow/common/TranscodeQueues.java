package io.github.yoonki1207.floflow.common;

/**
 * Names of the queues the api and the transcode-worker talk over. Both apps use these constants,
 * so the names cannot drift apart.
 */
public final class TranscodeQueues {

    /** api to transcode-worker: transcode this original. Carries {@link TranscodeRequest}. */
    public static final String REQUESTS = "transcode.requests";

    /**
     * Requests the transcode-worker gave up on after its retries. RabbitMQ moves them here instead
     * of dropping them.
     */
    public static final String REQUESTS_DLQ = REQUESTS + ".dlq";

    private TranscodeQueues() {
    }

}
