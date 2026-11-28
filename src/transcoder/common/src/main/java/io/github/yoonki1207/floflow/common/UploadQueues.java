package io.github.yoonki1207.floflow.common;

/**
 * Names of the queues the api and the worker talk over. Both apps use these constants, so the
 * names cannot drift apart.
 */
public final class UploadQueues {

    /** api to worker: check this uploaded file. Carries {@link UploadValidationRequest}. */
    public static final String VALIDATION_REQUESTS = "upload.validation.requests";

    /** worker to api: here is the verdict. Carries {@link UploadValidationResult}. */
    public static final String VALIDATION_RESULTS = "upload.validation.results";

    /**
     * Requests the worker gave up on after its retries. RabbitMQ moves them here instead of
     * dropping them, and the api marks their uploads FAILED.
     */
    public static final String VALIDATION_REQUESTS_DLQ = VALIDATION_REQUESTS + ".dlq";

    /**
     * Verdicts the api could not record after its retries. Nothing reads this queue, so the
     * messages stay here for a person to inspect.
     */
    public static final String VALIDATION_RESULTS_DLQ = VALIDATION_RESULTS + ".dlq";

    private UploadQueues() {
    }

}
