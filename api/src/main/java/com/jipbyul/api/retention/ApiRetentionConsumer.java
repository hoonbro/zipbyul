package com.jipbyul.api.retention;

import com.jipbyul.api.retention.application.service.ApiRetentionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "retention.enabled", havingValue = "true", matchIfMissing = true)
public class ApiRetentionConsumer {

    private static final Logger log = LoggerFactory.getLogger(ApiRetentionConsumer.class);
    private final ApiRetentionService service;

    public ApiRetentionConsumer(ApiRetentionService service) {
        this.service = service;
    }

    @Scheduled(cron = "${retention.api-cron:0 30 3 * * *}", zone = "Asia/Seoul")
    public void run() {
        var result = service.runOnce();
        log.info("API retention deleted={} delivery={} inbox={} digest={} audit={} legacyDryRun={} oldest={}",
                result.totalDeleted(), result.deliveries(), result.inboxes(), result.digestRuns(),
                result.replayAudits(), result.legacyCandidates(), result.watermark());
    }
}
