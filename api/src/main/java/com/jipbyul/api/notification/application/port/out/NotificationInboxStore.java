package com.jipbyul.api.notification.application.port.out;

import com.jipbyul.api.notification.application.api.NotificationInboxItem;
import java.util.List;
import java.util.UUID;

public interface NotificationInboxStore {
    List<NotificationInboxItem> findByUser(UUID anonymousId, int limit);
    void markRead(UUID anonymousId, long inboxId);
}
