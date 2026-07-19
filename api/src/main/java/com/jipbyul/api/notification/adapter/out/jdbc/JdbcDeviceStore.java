package com.jipbyul.api.notification.adapter.out.jdbc;

import com.jipbyul.api.notification.application.api.DeviceView;
import com.jipbyul.api.notification.application.port.out.DeviceStore;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcDeviceStore implements DeviceStore {
    private final JdbcClient jdbcClient;
    public JdbcDeviceStore(JdbcClient jdbcClient) { this.jdbcClient = jdbcClient; }

    @Override
    public DeviceView saveFcm(UUID userId, String token) {
        return jdbcClient.sql("""
                INSERT INTO user_devices (anonymous_id, kind, device_token)
                VALUES (:id, 'FCM', :token)
                ON CONFLICT (device_token) DO UPDATE SET anonymous_id=excluded.anonymous_id,
                    kind='FCM', push_enabled=true, failure_count=0
                RETURNING id, device_token, push_enabled
                """).param("id", userId).param("token", token).query(DeviceView.class).single();
    }

    @Override
    public DeviceView saveWebPush(UUID userId, String endpoint, String p256dh, String auth) {
        return jdbcClient.sql("""
                INSERT INTO user_devices (anonymous_id, kind, endpoint, p256dh, auth)
                VALUES (:id, 'WEBPUSH', :endpoint, :p256dh, :auth)
                ON CONFLICT (endpoint) WHERE endpoint IS NOT NULL DO UPDATE SET
                    anonymous_id=excluded.anonymous_id, kind='WEBPUSH', p256dh=excluded.p256dh,
                    auth=excluded.auth, push_enabled=true, failure_count=0
                RETURNING id, device_token, push_enabled
                """).param("id", userId).param("endpoint", endpoint).param("p256dh", p256dh)
                .param("auth", auth).query(DeviceView.class).single();
    }

    @Override
    public boolean delete(UUID userId, long deviceId) {
        return jdbcClient.sql("DELETE FROM user_devices WHERE id=:deviceId AND anonymous_id=:id")
                .param("deviceId", deviceId).param("id", userId).update() == 1;
    }
}
