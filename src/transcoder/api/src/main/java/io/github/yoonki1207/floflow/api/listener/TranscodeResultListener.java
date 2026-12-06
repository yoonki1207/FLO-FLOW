package io.github.yoonki1207.floflow.api.listener;

import io.github.yoonki1207.floflow.api.service.TranscodeJobService;
import io.github.yoonki1207.floflow.common.TranscodeQueues;
import io.github.yoonki1207.floflow.common.TranscodeResult;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Receives the transcode-worker's reports that a job finished and every HLS file is stored.
 */
@Component
public class TranscodeResultListener {

    private final TranscodeJobService transcodeJobService;

    public TranscodeResultListener(TranscodeJobService transcodeJobService) {
        this.transcodeJobService = transcodeJobService;
    }

    @RabbitListener(queues = TranscodeQueues.RESULTS)
    public void onResult(TranscodeResult result) {
        transcodeJobService.applyResult(result);
    }

}
