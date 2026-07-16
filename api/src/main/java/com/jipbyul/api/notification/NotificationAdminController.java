package com.jipbyul.api.notification;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 내부용 — 알림 워커를 1회 수동 실행(테스트/운영 점검). */
@RestController
@RequestMapping("/internal/notifications")
public class NotificationAdminController {

    private final NotificationDispatcher dispatcher;
    private final V2FanoutService v2FanoutService;
    private final boolean fanoutV2Enabled;
    private final NotificationReplayService replayService;

    public NotificationAdminController(
            NotificationDispatcher dispatcher,
            V2FanoutService v2FanoutService,
            NotificationReplayService replayService,
            @Value("${notification.fanout-v2.enabled:false}") boolean fanoutV2Enabled) {
        this.dispatcher = dispatcher;
        this.v2FanoutService = v2FanoutService;
        this.replayService = replayService;
        this.fanoutV2Enabled = fanoutV2Enabled;
    }

    @PostMapping("/run-once")
    public Map<String, Integer> runOnce() {
        return Map.of("processed", fanoutV2Enabled ? v2FanoutService.runOnce() : dispatcher.runOnce());
    }

    @PostMapping("/events/{id}/replay")
    public NotificationReplayService.ReplayResult replayEvent(
            @PathVariable long id, @RequestBody ReplayCommand command) {
        return replayService.replayEvent(id, command.reason());
    }

    @PostMapping("/deliveries/{id}/replay")
    public NotificationReplayService.ReplayResult replayDelivery(
            @PathVariable long id, @RequestBody ReplayCommand command) {
        return replayService.replayDelivery(id, command.reason());
    }

    public record ReplayCommand(String reason) {}
}
