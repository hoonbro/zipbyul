package com.jipbyul.api.notification.application.port.out;

import com.jipbyul.api.notification.domain.PushResult;
import com.jipbyul.api.notification.domain.PushTarget;
import java.util.Map;

public interface PushSender {
    String channel();
    PushResult send(PushTarget target, String title, String body, Map<String, String> data);
    boolean isEnabled();
}
