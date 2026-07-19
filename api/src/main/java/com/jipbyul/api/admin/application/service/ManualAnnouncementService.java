package com.jipbyul.api.admin.application.service;

import com.jipbyul.api.admin.application.api.ManualAnnouncementCommand;
import com.jipbyul.api.admin.application.api.ManualAnnouncementQueueView;
import com.jipbyul.api.admin.application.port.out.ManualAnnouncementStore;
import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class ManualAnnouncementService {

    private static final Set<String> SH_SUPPLY = Set.of(
            "YOUTH_SAFE_HOUSE", "LONG_TERM_JEONSE", "PURCHASE_RENTAL", "HAPPY_HOUSE");

    private final ManualAnnouncementStore store;

    public ManualAnnouncementService(ManualAnnouncementStore store) {
        this.store = store;
    }

    public ManualAnnouncementQueueView enqueue(ManualAnnouncementCommand command, boolean draft) {
        if (draft) {
            validateDraft(command);
        } else {
            validatePublish(command);
        }
        return store.enqueue(command, draft ? "DRAFT" : "PENDING");
    }

    public ManualAnnouncementQueueView publish(long id) {
        ManualAnnouncementCommand command = store.findDraft(id)
                .orElseThrow(ManualAnnouncementService::draftNotFound);
        validatePublish(command);
        return store.publish(id).orElseThrow(ManualAnnouncementService::draftNotFound);
    }

    public List<ManualAnnouncementQueueView> list(int limit) {
        return store.list(Math.min(Math.max(limit, 1), 100));
    }

    private void validatePublish(ManualAnnouncementCommand command) {
        String supplyType = trim(command.supplyType());
        if (!SH_SUPPLY.contains(supplyType)) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "지원하지 않는 SH 공급유형입니다.");
        }
        if (trim(command.title()).isBlank()) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "공고 제목이 필요합니다.");
        }
        validateRegions(command, true);
        validateDates(command);
    }

    private void validateDraft(ManualAnnouncementCommand command) {
        String supplyType = trim(command.supplyType());
        if (!supplyType.isBlank() && !SH_SUPPLY.contains(supplyType)) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "지원하지 않는 SH 공급유형입니다.");
        }
        validateRegions(command, false);
        validateDates(command);
    }

    private void validateDates(ManualAnnouncementCommand command) {
        LocalDate start = parseDate(command.applyStart(), "applyStart");
        LocalDate end = parseDate(command.applyEnd(), "applyEnd");
        parseDate(command.publishedDate(), "publishedDate");
        if (start != null && end != null && end.isBefore(start)) {
            throw new ApiException(ErrorCode.INVALID_DATE_RANGE, "접수 마감이 접수 시작보다 빠릅니다.");
        }
    }

    private void validateRegions(ManualAnnouncementCommand command, boolean required) {
        String primary = trim(command.guName());
        List<String> regions = command.regions() == null
                ? List.of()
                : command.regions().stream()
                        .map(ManualAnnouncementService::trim)
                        .filter(region -> !region.isBlank())
                        .distinct()
                        .toList();
        if (required && primary.isBlank() && regions.isEmpty()) {
            throw new ApiException(ErrorCode.INVALID_REGION, "자치구가 하나 이상 필요합니다.");
        }
        if (!primary.isBlank()) {
            requireRegion(primary);
        }
        regions.forEach(this::requireRegion);
    }

    private void requireRegion(String guName) {
        if (!store.regionExists(guName)) {
            throw new ApiException(ErrorCode.INVALID_REGION, "지원하지 않는 자치구입니다: " + guName);
        }
    }

    private static LocalDate parseDate(String value, String field) {
        String normalized = trim(value);
        if (normalized.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(normalized);
        } catch (DateTimeParseException e) {
            throw new ApiException(
                    ErrorCode.INVALID_DATE_RANGE, field + "는 YYYY-MM-DD 형식이어야 합니다.");
        }
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static ApiException draftNotFound() {
        return new ApiException(ErrorCode.ANNOUNCEMENT_NOT_FOUND, "임시저장 공고를 찾을 수 없습니다.");
    }
}
