package io.github.yoonki1207.floflow.api.listener;

import io.github.yoonki1207.floflow.api.service.CoverService;
import io.github.yoonki1207.floflow.common.CoverQueues;
import io.github.yoonki1207.floflow.common.CoverRequest;
import io.github.yoonki1207.floflow.common.CoverResult;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
public class CoverResultListener {

    private final CoverService covers;

    public CoverResultListener(CoverService covers) {
        this.covers = covers;
    }

    @RabbitListener(queues = CoverQueues.RESULTS)
    public void onResult(CoverResult result) {
        covers.applyResult(result);
    }

    @RabbitListener(queues = CoverQueues.REQUESTS_DLQ)
    public void onFailedRequest(CoverRequest request) {
        covers.markFailed(request.coverId());
    }

}
