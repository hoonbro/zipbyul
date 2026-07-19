package com.jipbyul.api.announcement.application.api;

public record AnnouncementAttachment(
        long id,
        String fileType,
        String fileName,
        String fileUrl) {}
