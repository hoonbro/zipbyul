package com.jipbyul.api.notification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 기존 사용자에게 누락된 digest cursor를 애플리케이션 기동 시 초기화한다. */
@Component
@ConditionalOnProperty(name = "notification.consumer.enabled", havingValue = "true", matchIfMissing = true)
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
