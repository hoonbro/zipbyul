package com.jipbyul.api.admin.application.service;

import com.jipbyul.api.admin.application.api.PolicyEventCommand;
import com.jipbyul.api.admin.application.api.PolicyEventView;
import com.jipbyul.api.admin.application.port.out.PolicyEventStore;
import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class PolicyEventService {

    private final PolicyEventStore store;

    public PolicyEventService(PolicyEventStore store) {
        this.store = store;
    }

    public PolicyEventView create(String title, LocalDate date, String url, Boolean wide) {
        String normalizedTitle = title == null ? "" : title.trim();
        if (normalizedTitle.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "정책 일정 제목이 필요합니다.");
        }
        if (date == null) {
            throw new ApiException(ErrorCode.INVALID_DATE_RANGE, "일정 날짜(eventDate)가 필요합니다.");
        }
        return store.save(new PolicyEventCommand(
                normalizedTitle, date, normalizeUrl(url), wide == null || wide));
    }

    public List<PolicyEventView> list(int limit) {
        return store.list(Math.min(Math.max(limit, 1), 100));
    }

    private String normalizeUrl(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            URI uri = new URI(value.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || uri.getHost() == null
                    || uri.getUserInfo() != null) {
                throw invalidUrl();
            }
            return uri.normalize().toASCIIString();
        } catch (URISyntaxException e) {
            throw invalidUrl();
        }
    }

    private ApiException invalidUrl() {
        return new ApiException(ErrorCode.INVALID_ENUM, "sourceUrl은 자격정보 없는 https URL이어야 합니다.");
    }
}
