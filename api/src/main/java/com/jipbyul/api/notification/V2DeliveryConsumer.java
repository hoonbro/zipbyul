package com.jipbyul.api.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "notification.consumer.enabled", havingValue = "true", matchIfMissing = true)
public class V2DeliveryConsumer {

    private static final Logger log = LoggerFactory.getLogger(V2DeliveryConsumer.class);
    private final V2DeliveryService deliveryService;

    public V2DeliveryConsumer(V2DeliveryService deliveryService) {
        this.deliveryService = deliveryService;
    }

    @Scheduled(fixedDelayString = "${notification.delivery.poll-interval-ms:5000}")
    public void poll() {
        int processed = deliveryService.runOnce();
        if (processed > 0) {
            log.info("V2 delivery 워커: {}건 처리", processed);
        }
    }
}
