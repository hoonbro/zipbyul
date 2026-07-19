package com.jipbyul.api.notification.application.port.out;

import com.jipbyul.api.notification.application.api.DeviceView;
import java.util.UUID;

public interface DeviceStore {
    DeviceView saveFcm(UUID userId, String token);
    DeviceView saveWebPush(UUID userId, String endpoint, String p256dh, String auth);
    boolean delete(UUID userId, long deviceId);
}
