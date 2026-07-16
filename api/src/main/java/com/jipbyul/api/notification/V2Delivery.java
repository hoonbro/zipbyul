package com.jipbyul.api.notification;

import com.jipbyul.api.notification.push.PushTarget;
import java.util.UUID;

record V2Delivery(
        long id,
        long deviceId,
        String provider,
        PushTarget target,
        String title,
        String body,
        String link,
        String refType,
        Long refId,
        UUID claimToken) {}
