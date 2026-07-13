package com.jipbyul.api.announcement.dto;

public record AnnouncementAttachment(
        long id,
        String fileType,
        String fileName,
        String fileUrl) {}
