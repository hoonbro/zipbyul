package com.jipbyul.api.notification;

import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 내부용 — 알림 워커를 1회 수동 실행(테스트/운영 점검). */
@RestController
@RequestMapping("/internal/notifications")
public class NotificationAdminController {

    private final V2FanoutService v2FanoutService;
    private final NotificationReplayService replayService;

    public NotificationAdminController(
            V2FanoutService v2FanoutService,
            NotificationReplayService replayService) {
        this.v2FanoutService = v2FanoutService;
        this.replayService = replayService;
    }

    @PostMapping("/run-once")
    public Map<String, Integer> runOnce() {
        return Map.of("processed", v2FanoutService.runOnce());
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
