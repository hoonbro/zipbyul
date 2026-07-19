package com.jipbyul.api.notification.domain;

public record PushTarget(String token, String endpoint, String p256dh, String auth) {
    public static PushTarget fcm(String token) { return new PushTarget(token, null, null, null); }
    public static PushTarget webpush(String endpoint, String p256dh, String auth) {
        return new PushTarget(null, endpoint, p256dh, auth);
    }
}
