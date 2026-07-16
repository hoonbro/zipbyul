package com.jipbyul.api.notification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** delivery-v2 선배포 시 기존 digest 사용자의 cutover 기준 cursor를 먼저 고정한다. */
@Component
@ConditionalOnProperty(name = "notification.delivery-v2.enabled", havingValue = "true")
public class V2DigestCursorInitializer {

    private final V2DigestService digestService;

    public V2DigestCursorInitializer(V2DigestService digestService) {
        this.digestService = digestService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initialize() {
        digestService.initializeMissingCursors();
    }
}
