package com.jipbyul.api.notification;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.notification.application.api.DeviceCommand;
import com.jipbyul.api.notification.application.api.DeviceView;
import com.jipbyul.api.notification.application.port.out.DeviceStore;
import com.jipbyul.api.user.application.api.ActiveUserGuard;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeviceService {
    private final DeviceStore store;
    private final ActiveUserGuard users;

    public DeviceService(DeviceStore store, ActiveUserGuard users) {
        this.store = store;
        this.users = users;
    }

    @Transactional
    public DeviceView register(UUID userId, DeviceCommand command) {
        users.requireActive(userId);
        String kind = command.kind() == null || command.kind().isBlank()
                ? "FCM" : command.kind().trim().toUpperCase();
        return switch (kind) {
            case "FCM" -> {
                require(command.token(), "FCM 등록에는 deviceToken이 필요합니다.");
                yield store.saveFcm(userId, command.token());
            }
            case "WEBPUSH" -> {
                require(command.endpoint(), "WebPush 등록에는 endpoint·p256dh·auth가 필요합니다.");
                require(command.p256dh(), "WebPush 등록에는 endpoint·p256dh·auth가 필요합니다.");
                require(command.auth(), "WebPush 등록에는 endpoint·p256dh·auth가 필요합니다.");
                yield store.saveWebPush(userId, command.endpoint(), command.p256dh(), command.auth());
            }
            default -> throw new ApiException(ErrorCode.INVALID_ENUM, "지원하지 않는 푸시 채널: " + kind);
        };
    }

    @Transactional
    public void unregister(UUID userId, long deviceId) {
        users.requireActive(userId);
        if (!store.delete(userId, deviceId)) throw new ApiException(ErrorCode.DEVICE_NOT_FOUND);
    }

    private void require(String value, String message) {
        if (value == null || value.isBlank()) throw new ApiException(ErrorCode.INVALID_ENUM, message);
    }
}
