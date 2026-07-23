package com.jipbyul.api.notification;

import com.jipbyul.api.notification.dto.NotificationLogItem;
import com.jipbyul.api.notification.application.service.NotificationInboxService;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;

/** 앱 내 알림함 — notification_inbox 공개 projection 조회. */
@RestController
@RequestMapping("/v1/notifications")
public class NotificationController {

    private final NotificationInboxService inboxService;

    public NotificationController(NotificationInboxService inboxService) {
        this.inboxService = inboxService;
    }

    @GetMapping
    public List<NotificationLogItem> list(
            @RequestHeader("X-Anonymous-Id") UUID anonymousId,
            @RequestParam(defaultValue = "30") int limit) {
        return inboxService.list(anonymousId, limit).stream()
                .map(item -> new NotificationLogItem(
                        item.id(), item.source(), item.domainEventId(), item.channel(), item.status(),
                        item.finalScore(), item.occurredAt(), item.title(), item.body(), item.link(),
                        item.refType(), item.refId(), item.readState(), item.readAt()))
                .toList();
    }

    @PatchMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(
            @RequestHeader("X-Anonymous-Id") UUID anonymousId,
            @PathVariable long id) {
        inboxService.markRead(anonymousId, id);
    }
}
