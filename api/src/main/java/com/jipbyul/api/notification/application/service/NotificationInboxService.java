package com.jipbyul.api.notification.application.service;

import com.jipbyul.api.notification.application.api.NotificationInboxItem;
import com.jipbyul.api.notification.application.port.out.NotificationInboxStore;
import com.jipbyul.api.user.application.api.ActiveUserGuard;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class NotificationInboxService {
    private final NotificationInboxStore store;
    private final ActiveUserGuard users;

    public NotificationInboxService(NotificationInboxStore store, ActiveUserGuard users) {
        this.store = store;
        this.users = users;
    }

    public List<NotificationInboxItem> list(UUID anonymousId, int limit) {
        users.requireActive(anonymousId);
        return store.findByUser(anonymousId, Math.min(Math.max(limit, 1), 100));
    }

    public void markRead(UUID anonymousId, long inboxId) {
        users.requireActive(anonymousId);
        store.markRead(anonymousId, inboxId);
    }
}
