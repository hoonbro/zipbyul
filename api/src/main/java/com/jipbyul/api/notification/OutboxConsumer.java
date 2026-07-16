package com.jipbyul.api.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 폴링 워커. notification.consumer.enabled=true 일 때만 활성. */
@Component
@ConditionalOnExpression("${notification.consumer.enabled:true} and not ${notification.fanout-v2.enabled:false}")
public class OutboxConsumer {

    private static final Logger log = LoggerFactory.getLogger(OutboxConsumer.class);

    private final NotificationDispatcher dispatcher;

    public OutboxConsumer(NotificationDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${notification.consumer.poll-interval-ms:60000}")
    public void poll() {
        int processed = dispatcher.runOnce();
        int delivered = dispatcher.dispatchDue();
        if (processed > 0 || delivered > 0) {
            log.info("알림 워커: 이벤트 {}건 처리, 예약 알림 {}건 전달", processed, delivered);
        }
    }
}
