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

    private UploadQueues() {
    }

}
