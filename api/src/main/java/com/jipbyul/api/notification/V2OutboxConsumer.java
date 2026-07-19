package com.jipbyul.api.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** domain event를 inbox와 기기별 delivery로 fan-out하는 단일 consumer. */
@Component
@ConditionalOnProperty(name = "notification.consumer.enabled", havingValue = "true", matchIfMissing = true)
public class V2OutboxConsumer {

    private static final Logger log = LoggerFactory.getLogger(V2OutboxConsumer.class);
    private final V2FanoutService fanoutService;

    public V2OutboxConsumer(V2FanoutService fanoutService) {
        this.fanoutService = fanoutService;
    }

    @Scheduled(fixedDelayString = "${notification.consumer.poll-interval-ms:60000}")
    public void poll() {
        int processed = fanoutService.runOnce();
        if (processed > 0) {
            log.info("V2 fan-out 워커: 이벤트 {}건 처리", processed);
        }
    }
}
