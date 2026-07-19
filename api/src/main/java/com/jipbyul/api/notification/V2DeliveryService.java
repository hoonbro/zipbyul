package com.jipbyul.api.notification;

import com.jipbyul.api.notification.application.port.out.PushSender;
import com.jipbyul.api.notification.domain.PushResult;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Provider 호출을 DB 트랜잭션 밖에서 수행하고 결과만 claim-token CAS로 반영한다. */
@Service
public class V2DeliveryService {

    private static final Logger log = LoggerFactory.getLogger(V2DeliveryService.class);

    private final V2DeliveryClaimer claimer;
    private final Map<String, PushSender> senders;

    public V2DeliveryService(V2DeliveryClaimer claimer, List<PushSender> senders) {
        this.claimer = claimer;
        this.senders = senders.stream().collect(Collectors.toMap(PushSender::channel, sender -> sender));
    }

    public int runOnce() {
        List<V2Delivery> deliveries = claimer.claim();
        for (V2Delivery delivery : deliveries) {
            PushSender sender = senders.get(delivery.provider());
            PushResult result;
            try {
                result = sender == null
                        ? PushResult.configuration("NO_SENDER_" + delivery.provider())
                        : sender.send(delivery.target(), delivery.title(), delivery.body(), payload(delivery));
            } catch (RuntimeException e) {
                result = PushResult.retryable("PROVIDER_UNEXPECTED");
                log.error("V2 provider 호출 예외 delivery={} provider={}",
                        delivery.id(), delivery.provider(), e);
            }
            if (result.outcome() == com.jipbyul.api.notification.domain.PushOutcome.CONFIGURATION) {
                log.error("V2 push 설정 오류 delivery={} provider={} code={}",
                        delivery.id(), delivery.provider(), result.failureCode());
            }
            if (!claimer.complete(delivery, result)) {
                log.warn("V2 delivery fencing 실패 delivery={}", delivery.id());
            }
        }
        return deliveries.size();
    }

    private Map<String, String> payload(V2Delivery delivery) {
        Map<String, String> data = new HashMap<>();
        data.put("deliveryId", String.valueOf(delivery.id()));
        data.put("link", "/");
        if (delivery.refType() != null) {
            data.put("refType", delivery.refType());
        }
        if (delivery.refId() != null) {
            data.put("refId", String.valueOf(delivery.refId()));
        }
        return data;
    }
}
