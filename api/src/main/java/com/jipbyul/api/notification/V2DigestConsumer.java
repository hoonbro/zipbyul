package com.jipbyul.api.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "notification.consumer.enabled", havingValue = "true", matchIfMissing = true)
public class V2DigestConsumer {

    private static final Logger log = LoggerFactory.getLogger(V2DigestConsumer.class);
    private final V2DigestService digestService;

    public V2DigestConsumer(V2DigestService digestService) {
        this.digestService = digestService;
    }

    @Scheduled(fixedDelayString = "${notification.digest.poll-interval-ms:60000}")
    public void poll() {
        int generated = digestService.runOnce();
        if (generated > 0) {
            log.info("V2 digest 워커: 사용자 {}명 처리", generated);
        }
    }
}
