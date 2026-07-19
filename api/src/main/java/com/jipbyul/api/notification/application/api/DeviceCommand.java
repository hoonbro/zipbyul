package com.jipbyul.api.notification.application.api;

public record DeviceCommand(String kind, String token, String endpoint, String p256dh, String auth) {}
