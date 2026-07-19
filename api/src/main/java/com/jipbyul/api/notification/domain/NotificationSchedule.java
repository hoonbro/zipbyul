package com.jipbyul.api.notification.domain;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

public final class NotificationSchedule {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private NotificationSchedule() {}

    public static boolean inDnd(LocalTime time, LocalTime start, LocalTime end) {
        if (start == null || end == null || start.equals(end)) {
            return false;
        }
        if (start.isBefore(end)) {
            return !time.isBefore(start) && time.isBefore(end);
        }
        return !time.isBefore(start) || time.isBefore(end);
    }

    public static OffsetDateTime nextAllowedAt(OffsetDateTime now, LocalTime start, LocalTime end) {
        if (!inDnd(now.toLocalTime(), start, end)) {
            return now;
        }
        LocalDate endDate = now.toLocalDate();
        if (start.isAfter(end) && !now.toLocalTime().isBefore(start)) {
            endDate = endDate.plusDays(1);
        }
        return endDate.atTime(end).atZone(KST).toOffsetDateTime();
    }

    public static OffsetDateTime nextDigestAt(
            OffsetDateTime now, LocalTime digestTime, LocalTime dndStart, LocalTime dndEnd) {
        LocalTime effectiveTime = digestTime == null ? LocalTime.of(8, 0) : digestTime;
        OffsetDateTime scheduled = now.toLocalDate().atTime(effectiveTime).atZone(KST).toOffsetDateTime();
        if (!scheduled.isAfter(now)) {
            scheduled = scheduled.plusDays(1);
        }
        return nextAllowedAt(scheduled, dndStart, dndEnd);
    }
}
