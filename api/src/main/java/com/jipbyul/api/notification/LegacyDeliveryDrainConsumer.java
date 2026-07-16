package com.jipbyul.api.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** V2 fan-out 전환 뒤 남아 있는 legacy PENDING/DIGEST queue만 계속 drain한다. */
@Component
@ConditionalOnExpression("${notification.consumer.enabled:true} and ${notification.fanout-v2.enabled:false}")
public class LegacyDeliveryDrainConsumer {

    private static final Logger log = LoggerFactory.getLogger(LegacyDeliveryDrainConsumer.class);
    private final NotificationDispatcher dispatcher;

    public LegacyDeliveryDrainConsumer(NotificationDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${notification.consumer.poll-interval-ms:60000}")
    public void poll() {
        int delivered = dispatcher.dispatchDue();
        if (delivered > 0) {
            log.info("legacy delivery drain: {}건 처리", delivered);
        }
    }
}
