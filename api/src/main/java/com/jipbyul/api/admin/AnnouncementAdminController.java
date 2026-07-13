package com.jipbyul.api.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내부용 — 운영자가 SH 공공임대 공고를 수동 등록한다.
 * 공식 API가 없는(C등급) SH 콘텐츠 입력 경로. 쓰기 경계 유지를 위해 Spring은
 * manual_announcement_queue에만 INSERT하고, 공고 본체 적재는 수집기(Python)가
 * 큐를 드레인하며 기존 upsert_announcement 경로로 처리한다.
 */
@RestController
@RequestMapping("/internal/admin/announcement")
public class AnnouncementAdminController {

    private static final Set<String> SH_SUPPLY = Set.of(
            "YOUTH_SAFE_HOUSE", "LONG_TERM_JEONSE", "PURCHASE_RENTAL", "HAPPY_HOUSE");
    private static final String QUEUE_COLUMNS =
            "id, status, announcement_id, message, requested_at, processed_at, "
                    + "payload ->> 'title' AS title, "
                    + "payload ->> 'supplyType' AS supply_type, "
                    + "payload ->> 'guName' AS gu_name";

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public AnnouncementAdminController(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    @PostMapping
    public QueueItem enqueue(
            @RequestBody AnnouncementCommand command,
            @RequestParam(defaultValue = "false") boolean draft) {
        if (draft) {
            validateDraft(command);
        } else {
            validatePublish(command);
        }

        String payload = serialize(command);
        String status = draft ? "DRAFT" : "PENDING";
        return jdbcClient.sql("""
                INSERT INTO manual_announcement_queue (payload, status)
                VALUES (:payload::jsonb, :status)
                RETURNING
                """ + QUEUE_COLUMNS)
                .param("payload", payload)
                .param("status", status)
                .query(AnnouncementAdminController::map)
                .single();
    }

    @PostMapping("/{id}/publish")
    public QueueItem publish(@PathVariable long id) {
        String payload = jdbcClient.sql("""
                SELECT payload::text
                FROM manual_announcement_queue
                WHERE id = :id AND status = 'DRAFT'
                """)
                .param("id", id)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new ApiException(ErrorCode.ANNOUNCEMENT_NOT_FOUND,
                        "임시저장 공고를 찾을 수 없습니다."));

        AnnouncementCommand command = deserialize(payload);
        validatePublish(command);

        return jdbcClient.sql("""
                UPDATE manual_announcement_queue
                SET status = 'PENDING',
                    message = NULL,
                    announcement_id = NULL,
                    requested_at = now(),
                    processed_at = NULL
                WHERE id = :id AND status = 'DRAFT'
                RETURNING
                """ + QUEUE_COLUMNS)
                .param("id", id)
                .query(AnnouncementAdminController::map)
                .single();
    }

    @GetMapping
    public List<QueueItem> list(@RequestParam(defaultValue = "20") int limit) {
        return jdbcClient.sql("""
                SELECT
                """ + QUEUE_COLUMNS + "\n" + """
                FROM manual_announcement_queue
                ORDER BY requested_at DESC
                LIMIT :limit
                """)
                .param("limit", Math.min(Math.max(limit, 1), 100))
                .query(AnnouncementAdminController::map)
                .list();
    }

    private void validatePublish(AnnouncementCommand command) {
        String supplyType = trim(command.supplyType());
        if (!SH_SUPPLY.contains(supplyType)) {
            throw new ApiException(ErrorCode.INVALID_ENUM,
                    "지원하지 않는 SH 공급유형입니다.");
        }
        if (trim(command.title()).isBlank()) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "공고 제목이 필요합니다.");
        }
        validateRegions(command, true);
        LocalDate start = parseDate(command.applyStart(), "applyStart");
        LocalDate end = parseDate(command.applyEnd(), "applyEnd");
        parseDate(command.publishedDate(), "publishedDate");
        if (start != null && end != null && end.isBefore(start)) {
            throw new ApiException(ErrorCode.INVALID_DATE_RANGE, "접수 마감이 접수 시작보다 빠릅니다.");
        }
    }

    private void validateDraft(AnnouncementCommand command) {
        String supplyType = trim(command.supplyType());
        if (!supplyType.isBlank() && !SH_SUPPLY.contains(supplyType)) {
            throw new ApiException(ErrorCode.INVALID_ENUM,
                    "지원하지 않는 SH 공급유형입니다.");
        }
        validateRegions(command, false);
        LocalDate start = parseDate(command.applyStart(), "applyStart");
        LocalDate end = parseDate(command.applyEnd(), "applyEnd");
        parseDate(command.publishedDate(), "publishedDate");
        if (start != null && end != null && end.isBefore(start)) {
            throw new ApiException(ErrorCode.INVALID_DATE_RANGE, "접수 마감이 접수 시작보다 빠릅니다.");
        }
    }

    private String serialize(AnnouncementCommand command) {
        try {
            return objectMapper.writeValueAsString(command);
        } catch (JsonProcessingException e) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "입력 직렬화에 실패했습니다.");
        }
    }

    private AnnouncementCommand deserialize(String payload) {
        try {
            return objectMapper.readValue(payload, AnnouncementCommand.class);
        } catch (JsonProcessingException e) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "임시저장 입력을 읽을 수 없습니다.");
        }
    }

    private void requireRegion(String guName) {
        if (guName.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_REGION, "자치구(guName)가 필요합니다.");
        }
        int found = jdbcClient.sql("SELECT count(*) FROM region_code WHERE gu_name = :gu")
                .param("gu", guName)
                .query(Integer.class)
                .single();
        if (found == 0) {
            throw new ApiException(ErrorCode.INVALID_REGION, "지원하지 않는 자치구입니다: " + guName);
        }
    }

    private void validateRegions(AnnouncementCommand command, boolean required) {
        String primary = trim(command.guName());
        List<String> regions = command.regions() == null ? List.of() : command.regions().stream()
                .map(AnnouncementAdminController::trim)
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

    private static LocalDate parseDate(String value, String field) {
        String v = trim(value);
        if (v.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(v);
        } catch (DateTimeParseException e) {
            throw new ApiException(ErrorCode.INVALID_DATE_RANGE, field + "는 YYYY-MM-DD 형식이어야 합니다.");
        }
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static QueueItem map(ResultSet rs, int rowNum) throws SQLException {
        return new QueueItem(
                rs.getLong("id"),
                rs.getString("status"),
                rs.getObject("announcement_id", Long.class),
                rs.getString("message"),
                rs.getObject("requested_at", OffsetDateTime.class),
                rs.getObject("processed_at", OffsetDateTime.class),
                rs.getString("title"),
                rs.getString("supply_type"),
                rs.getString("gu_name"));
    }

    public record AnnouncementCommand(
            String title,
            String supplyType,
            String guName,
            String dongName,
            String applyStart,
            String applyEnd,
            String winnerDate,
            String contractDate,
            String sourceUrl,
            List<Unit> units,
            List<String> regions,
            String recruitmentType,
            List<String> targetGroups,
            String publishedDate,
            String noticeStatus,
            List<Site> sites,
            List<Attachment> attachments) {}

    public record Unit(String houseType, Double areaM2, Integer supplyCount, Long supplyAmountManwon) {}

    public record Site(
            String sourceSiteRef, String siteKind, String name, String address,
            String guName, String dongName, List<Offering> offerings) {}

    public record Offering(
            String targetGroup, String houseType, Double areaM2, Integer totalCount,
            Integer supplyCount, Integer waitlistCount, Long depositMinWon,
            Long depositMaxWon, Long monthlyRentMinWon, Long monthlyRentMaxWon,
            String termsText) {}

    public record Attachment(String fileType, String fileName, String fileUrl) {}

    public record QueueItem(
            long id, String status, Long announcementId, String message,
            OffsetDateTime requestedAt, OffsetDateTime processedAt,
            String title, String supplyType, String guName) {}
}
