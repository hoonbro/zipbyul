package com.jipbyul.api.announcement;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.announcement.dto.AnnouncementDetail;
import com.jipbyul.api.announcement.dto.AnnouncementAttachment;
import com.jipbyul.api.announcement.dto.AnnouncementEligibility;
import com.jipbyul.api.announcement.dto.AnnouncementListResponse;
import com.jipbyul.api.announcement.dto.AnnouncementOffering;
import com.jipbyul.api.announcement.dto.AnnouncementSchedule;
import com.jipbyul.api.announcement.dto.AnnouncementSite;
import com.jipbyul.api.announcement.dto.AnnouncementSummary;
import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.common.Times;
import com.jipbyul.api.margin.SafetyMarginService;
import com.jipbyul.api.margin.dto.AnnouncementMargin;
import com.jipbyul.api.margin.dto.UnitMargin;
import com.jipbyul.api.region.RegionScope;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Service;

@Service
public class AnnouncementService {

    /** 마진 등급 필터는 등급을 조회 시 일괄 계산해야 해서 후보 전체를 가져온다 — 폭주 방지 캡. */
    private static final int MARGIN_FILTER_CAP = 500;

    private static final String SELECT_SQL = """
            SELECT ha.id, ha.pblanc_no, ha.title, ha.supply_type, ha.gu_name,
                   ha.apply_start, ha.apply_end, ha.winner_announce_date,
                   ha.source_url, sr.name AS source_name,
                   ha.source_code AS provider_code, ha.presentation_type,
                   ha.recruitment_type, ha.target_groups, ha.published_date,
                   ha.notice_status,
                   COALESCE((SELECT array_agg(ar.gu_name ORDER BY ar.is_primary DESC, ar.gu_name)
                             FROM announcement_region ar WHERE ar.announcement_id=ha.id),
                            ARRAY[]::varchar[]) AS regions,
                   (SELECT count(*) FROM announcement_site ast
                    WHERE ast.announcement_id=ha.id) AS site_count,
                   (SELECT sum(ao.supply_count) FROM announcement_site ast
                    JOIN announcement_offering ao ON ao.site_id=ast.id
                    WHERE ast.announcement_id=ha.id) AS total_supply_count,
                   (SELECT min(ao.deposit_min_won) FROM announcement_site ast
                    JOIN announcement_offering ao ON ao.site_id=ast.id
                    WHERE ast.announcement_id=ha.id) AS min_deposit_won,
                   (SELECT min(ao.monthly_rent_min_won) FROM announcement_site ast
                    JOIN announcement_offering ao ON ao.site_id=ast.id
                    WHERE ast.announcement_id=ha.id) AS min_monthly_rent_won
            FROM housing_announcements ha
            JOIN source_registry sr ON sr.source_code = ha.source_code
            """;
    private static final String ORDER_SQL = " ORDER BY ha.apply_end DESC NULLS LAST, ha.id DESC";

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;
    private final SafetyMarginService marginService;

    public AnnouncementService(JdbcClient jdbcClient, ObjectMapper objectMapper,
            SafetyMarginService marginService) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
        this.marginService = marginService;
    }

    public AnnouncementListResponse list(AnnouncementFilter f, UUID anonymousId, int page, int size) {
        List<String> regions = f.effectiveRegions();
        RegionScope scope = f.scope();
        if (!regions.isEmpty()) {
            regions.forEach(this::requireRegion);
            scope = null;   // 지역이 오면 scope 무시(계약: 배타)
        }
        if (scope == RegionScope.WATCH && anonymousId == null) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "scope=WATCH에는 X-Anonymous-Id가 필요합니다.");
        }
        List<String> supplyTypes = f.effectiveSupplyTypes();

        String filter = " WHERE ha.is_displayable = true"
                + (!regions.isEmpty() ? " AND (ha.gu_name IN (:regions) OR EXISTS "
                        + "(SELECT 1 FROM announcement_region ar WHERE ar.announcement_id=ha.id "
                        + "AND ar.gu_name IN (:regions)))" : "")
                + scopeCondition(scope)
                + (!supplyTypes.isEmpty() ? " AND ha.supply_type IN (:supplyTypes)" : "")
                + (hasText(f.providerCode()) ? " AND ha.source_code=:providerCode" : "")
                + (hasText(f.presentationType())
                        ? " AND ha.presentation_type=:presentationType" : "")
                + (hasText(f.recruitmentType())
                        ? " AND ha.recruitment_type=:recruitmentType" : "")
                + (f.targetGroups() != null && !f.targetGroups().isEmpty()
                        ? " AND EXISTS (SELECT 1 FROM unnest(ha.target_groups) tg "
                                + "WHERE tg IN (:targetGroups))" : "")
                + statusCondition(f.status())
                + (f.deadlineWithin() != null
                        ? " AND ha.apply_end >= :today AND ha.apply_end <= :deadlineDate" : "");

        if (f.hasMarginGrades()) {
            List<AnnouncementSummary> all = bindFilters(
                    jdbcClient.sql(SELECT_SQL + filter + ORDER_SQL + " LIMIT " + MARGIN_FILTER_CAP),
                    f, regions, scope, anonymousId, supplyTypes)
                    .query(this::mapSummary).list();
            Set<String> grades = f.marginGrades().stream()
                    .map(g -> g.toUpperCase(Locale.ROOT))
                    .collect(Collectors.toSet());
            List<AnnouncementSummary> filtered = attachMargins(all).stream()
                    .filter(it -> it.marginGrade() != null && grades.contains(it.marginGrade()))
                    .toList();
            List<AnnouncementSummary> pageItems = filtered.stream()
                    .skip((long) page * size).limit(size).toList();
            return new AnnouncementListResponse(pageItems, page, size, filtered.size());
        }

        long total = bindFilters(
                jdbcClient.sql("SELECT count(*) FROM housing_announcements ha" + filter),
                f, regions, scope, anonymousId, supplyTypes)
                .query(Long.class).single();

        List<AnnouncementSummary> items = bindFilters(
                jdbcClient.sql(SELECT_SQL + filter + ORDER_SQL + " LIMIT :size OFFSET :offset"),
                f, regions, scope, anonymousId, supplyTypes)
                .param("size", size)
                .param("offset", (long) page * size)
                .query(this::mapSummary).list();

        return new AnnouncementListResponse(attachMargins(items), page, size, total);
    }

    public AnnouncementDetail detail(long id) {
        AnnouncementMargin margin = marginService.compute(List.of(id)).get(id);
        DetailHeader header = jdbcClient.sql("""
                SELECT ha.id, ha.pblanc_no, ha.title, ha.supply_type, ha.gu_name, ha.bjd_code,
                       ha.apply_start, ha.apply_end, ha.winner_announce_date, ha.contract_date,
                       ha.source_url, ha.summary_json, ha.collected_at, ha.updated_at,
                       sr.name AS source_name, ha.source_code AS provider_code,
                       ha.presentation_type, ha.recruitment_type, ha.target_groups,
                       ha.published_date, ha.notice_status,
                       COALESCE((SELECT array_agg(ar.gu_name ORDER BY ar.is_primary DESC, ar.gu_name)
                                 FROM announcement_region ar WHERE ar.announcement_id=ha.id),
                                ARRAY[]::varchar[]) AS regions,
                       (SELECT count(*) FROM announcement_site ast
                        WHERE ast.announcement_id=ha.id) AS site_count,
                       (SELECT sum(ao.supply_count) FROM announcement_site ast
                        JOIN announcement_offering ao ON ao.site_id=ast.id
                        WHERE ast.announcement_id=ha.id) AS total_supply_count,
                       (SELECT min(ao.deposit_min_won) FROM announcement_site ast
                        JOIN announcement_offering ao ON ao.site_id=ast.id
                        WHERE ast.announcement_id=ha.id) AS min_deposit_won,
                       (SELECT min(ao.monthly_rent_min_won) FROM announcement_site ast
                        JOIN announcement_offering ao ON ao.site_id=ast.id
                        WHERE ast.announcement_id=ha.id) AS min_monthly_rent_won
                FROM housing_announcements ha
                JOIN source_registry sr ON sr.source_code = ha.source_code
                WHERE ha.id = :id AND ha.is_displayable = true
                """)
                .param("id", id)
                .query((rs, n) -> new DetailHeader(
                        rs.getLong("id"),
                        rs.getString("pblanc_no"),
                        rs.getString("title"),
                        rs.getString("supply_type"),
                        rs.getString("gu_name"),
                        rs.getString("bjd_code"),
                        rs.getObject("apply_start", LocalDate.class),
                        rs.getObject("apply_end", LocalDate.class),
                        rs.getObject("winner_announce_date", LocalDate.class),
                        rs.getObject("contract_date", LocalDate.class),
                        rs.getString("source_name"),
                        rs.getString("source_url"),
                        parseJson(rs.getString("summary_json")),
                        rs.getObject("collected_at", OffsetDateTime.class),
                        rs.getObject("updated_at", OffsetDateTime.class),
                        rs.getString("provider_code"),
                        rs.getString("presentation_type"),
                        rs.getString("recruitment_type"),
                        getStringList(rs, "target_groups"),
                        getStringList(rs, "regions"),
                        rs.getObject("published_date", LocalDate.class),
                        rs.getString("notice_status"),
                        rs.getLong("site_count"),
                        rs.getObject("total_supply_count", Long.class),
                        rs.getObject("min_deposit_won", Long.class),
                        rs.getObject("min_monthly_rent_won", Long.class)))
                .optional()
                .orElseThrow(() -> new ApiException(ErrorCode.ANNOUNCEMENT_NOT_FOUND));

        return new AnnouncementDetail(
                header.id(), header.pblancNo(), header.title(), header.supplyType(),
                header.regionName(), header.bjdCode(), header.applyStart(), header.applyEnd(),
                header.winnerAnnounceDate(), header.contractDate(), header.sourceName(),
                header.sourceUrl(), header.summary(), header.collectedAt(), header.updatedAt(), margin,
                header.providerCode(), header.presentationType(), header.recruitmentType(),
                header.targetGroups(), header.regions(), header.publishedDate(), header.noticeStatus(),
                header.siteCount(), header.totalSupplyCount(), header.minDepositWon(),
                header.minMonthlyRentWon(), loadSchedules(id), loadSites(id), loadAttachments(id),
                loadEligibilities(id));
    }

    private AnnouncementSummary mapSummary(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new AnnouncementSummary(
                rs.getLong("id"),
                rs.getString("pblanc_no"),
                rs.getString("title"),
                rs.getString("supply_type"),
                rs.getString("gu_name"),
                rs.getObject("apply_start", LocalDate.class),
                rs.getObject("apply_end", LocalDate.class),
                rs.getObject("winner_announce_date", LocalDate.class),
                rs.getString("source_name"),
                rs.getString("source_url"),
                null, null, null, null,
                rs.getString("provider_code"),
                rs.getString("presentation_type"),
                rs.getString("recruitment_type"),
                getStringList(rs, "target_groups"),
                getStringList(rs, "regions"),
                rs.getObject("published_date", LocalDate.class),
                rs.getString("notice_status"),
                rs.getLong("site_count"),
                rs.getObject("total_supply_count", Long.class),
                rs.getObject("min_deposit_won", Long.class),
                rs.getObject("min_monthly_rent_won", Long.class));
    }

    /** 대표 안전마진 등급·최고 마진 주택형(W2/M3 목록) — 캘린더와 동일하게 일괄 계산. */
    private List<AnnouncementSummary> attachMargins(List<AnnouncementSummary> items) {
        Map<Long, AnnouncementMargin> margins = marginService.compute(
                items.stream().map(AnnouncementSummary::id).toList());
        return items.stream().map(it -> {
            AnnouncementMargin m = margins.get(it.id());
            if (m == null) {
                return it;
            }
            UnitMargin best = m.units().stream()
                    .filter(u -> u.marginManwon() != null)
                    .max(Comparator.comparingLong(UnitMargin::marginManwon))
                    .orElse(null);
            return it.withMargin(m.representativeGrade(),
                    best != null ? best.houseType() : null,
                    best != null ? best.marginManwon() : null,
                    m.priceCap());
        }).toList();
    }

    private String statusCondition(AnnouncementStatus status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case OPEN -> " AND (ha.apply_start IS NULL OR ha.apply_start <= :today) AND ha.apply_end >= :today";
            case UPCOMING -> " AND ha.apply_start > :today";
            case CLOSED -> " AND ha.apply_end < :today";
        };
    }

    private String scopeCondition(RegionScope scope) {
        if (scope == null || scope == RegionScope.ALL) {
            return "";
        }
        if (scope == RegionScope.WATCH) {
            return """
                     AND (
                       (ha.gu_name IS NULL AND NOT EXISTS
                         (SELECT 1 FROM announcement_region ar WHERE ar.announcement_id=ha.id))
                       OR ha.gu_name IN
                         (SELECT gu_name FROM user_watch_regions WHERE anonymous_id=:scopeAnonId)
                       OR EXISTS (
                         SELECT 1 FROM announcement_region ar
                         WHERE ar.announcement_id=ha.id AND ar.gu_name IN
                           (SELECT gu_name FROM user_watch_regions WHERE anonymous_id=:scopeAnonId)
                       )
                     )
                    """;
        }
        return """
                 AND (
                   ha.gu_name IN
                     (SELECT gu_name FROM region_code WHERE sido_code=:scopeSido AND dong_name IS NULL)
                   OR EXISTS (
                     SELECT 1 FROM announcement_region ar
                     JOIN region_code rc ON rc.gu_name=ar.gu_name AND rc.dong_name IS NULL
                     WHERE ar.announcement_id=ha.id AND rc.sido_code=:scopeSido
                   )
                   OR (ha.gu_name IS NULL AND NOT EXISTS
                         (SELECT 1 FROM announcement_region ar WHERE ar.announcement_id=ha.id)
                       AND ha.summary_json ->> '지역' LIKE :scopeSidoName)
                 )
                """;
    }

    private StatementSpec bindFilters(StatementSpec spec, AnnouncementFilter f, List<String> regions,
            RegionScope scope, UUID anonymousId, List<String> supplyTypes) {
        if (!regions.isEmpty()) {
            spec = spec.param("regions", regions);
        }
        if (scope == RegionScope.SEOUL || scope == RegionScope.GYEONGGI) {
            spec = spec.param("scopeSido", scope.sidoCode());
            spec = spec.param("scopeSidoName", scope == RegionScope.SEOUL ? "서울%" : "경기%");
        } else if (scope == RegionScope.WATCH) {
            spec = spec.param("scopeAnonId", anonymousId);
        }
        if (!supplyTypes.isEmpty()) {
            spec = spec.param("supplyTypes", supplyTypes);
        }
        if (hasText(f.providerCode())) {
            spec = spec.param("providerCode", f.providerCode());
        }
        if (hasText(f.presentationType())) {
            spec = spec.param("presentationType", f.presentationType());
        }
        if (hasText(f.recruitmentType())) {
            spec = spec.param("recruitmentType", f.recruitmentType());
        }
        if (f.targetGroups() != null && !f.targetGroups().isEmpty()) {
            spec = spec.param("targetGroups", f.targetGroups());
        }
        if (f.status() != null || f.deadlineWithin() != null) {
            spec = spec.param("today", Times.today());
        }
        if (f.deadlineWithin() != null) {
            spec = spec.param("deadlineDate", Times.today().plusDays(f.deadlineWithin()));
        }
        return spec;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private List<AnnouncementSchedule> loadSchedules(long announcementId) {
        return jdbcClient.sql("""
                SELECT announcement_schedule_type, starts_at, ends_at, label
                FROM announcement_schedule
                WHERE announcement_id=:id
                ORDER BY starts_at NULLS LAST, id
                """)
                .param("id", announcementId)
                .query((rs, n) -> new AnnouncementSchedule(
                        rs.getString("announcement_schedule_type"),
                        rs.getObject("starts_at", OffsetDateTime.class),
                        rs.getObject("ends_at", OffsetDateTime.class),
                        rs.getString("label")))
                .list();
    }

    private List<AnnouncementSite> loadSites(long announcementId) {
        return jdbcClient.sql("""
                SELECT id, site_kind, name, address, gu_name, dong_name
                FROM announcement_site
                WHERE announcement_id=:id
                ORDER BY gu_name NULLS LAST, name NULLS LAST, id
                """)
                .param("id", announcementId)
                .query((rs, n) -> {
                    long siteId = rs.getLong("id");
                    return new AnnouncementSite(
                            siteId,
                            rs.getString("site_kind"),
                            rs.getString("name"),
                            rs.getString("address"),
                            rs.getString("gu_name"),
                            rs.getString("dong_name"),
                            loadOfferings(siteId));
                })
                .list();
    }

    private List<AnnouncementOffering> loadOfferings(long siteId) {
        return jdbcClient.sql("""
                SELECT id, target_group, house_type, area_m2, total_count, supply_count,
                       waitlist_count, deposit_min_won, deposit_max_won,
                       monthly_rent_min_won, monthly_rent_max_won, terms_text
                FROM announcement_offering
                WHERE site_id=:siteId
                ORDER BY area_m2 NULLS LAST, house_type NULLS LAST, id
                """)
                .param("siteId", siteId)
                .query((rs, n) -> new AnnouncementOffering(
                        rs.getLong("id"),
                        rs.getString("target_group"),
                        rs.getString("house_type"),
                        nullableDouble(rs, "area_m2"),
                        rs.getObject("total_count", Integer.class),
                        rs.getObject("supply_count", Integer.class),
                        rs.getObject("waitlist_count", Integer.class),
                        rs.getObject("deposit_min_won", Long.class),
                        rs.getObject("deposit_max_won", Long.class),
                        rs.getObject("monthly_rent_min_won", Long.class),
                        rs.getObject("monthly_rent_max_won", Long.class),
                        rs.getString("terms_text")))
                .list();
    }

    private List<AnnouncementAttachment> loadAttachments(long announcementId) {
        return jdbcClient.sql("""
                SELECT id, file_type, file_name, file_url
                FROM announcement_attachment
                WHERE announcement_id=:id
                ORDER BY id
                """)
                .param("id", announcementId)
                .query((rs, n) -> new AnnouncementAttachment(
                        rs.getLong("id"), rs.getString("file_type"),
                        rs.getString("file_name"), rs.getString("file_url")))
                .list();
    }

    private List<AnnouncementEligibility> loadEligibilities(long announcementId) {
        return jdbcClient.sql("""
                SELECT id, target_group, priority_rank, rules_json, note
                FROM announcement_eligibility
                WHERE announcement_id=:id
                ORDER BY target_group NULLS LAST, priority_rank NULLS LAST, id
                """)
                .param("id", announcementId)
                .query((rs, n) -> new AnnouncementEligibility(
                        rs.getLong("id"),
                        rs.getString("target_group"),
                        rs.getString("priority_rank"),
                        parseJson(rs.getString("rules_json")),
                        rs.getString("note")))
                .list();
    }

    private static List<String> getStringList(ResultSet rs, String column) throws SQLException {
        Array sqlArray = rs.getArray(column);
        if (sqlArray == null) {
            return List.of();
        }
        Object raw = sqlArray.getArray();
        if (raw instanceof String[] strings) {
            return List.of(strings);
        }
        Object[] objects = (Object[]) raw;
        return java.util.Arrays.stream(objects).map(String::valueOf).toList();
    }

    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        BigDecimal value = rs.getObject(column, BigDecimal.class);
        return value == null ? null : value.doubleValue();
    }

    private Map<String, Object> parseJson(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    private void requireRegion(String guName) {
        int found = jdbcClient.sql("SELECT count(*) FROM region_code WHERE gu_name = :gu")
                .param("gu", guName)
                .query(Integer.class)
                .single();
        if (found == 0) {
            throw new ApiException(ErrorCode.INVALID_REGION, "지원하지 않는 자치구입니다: " + guName);
        }
    }

    private record DetailHeader(
            long id,
            String pblancNo,
            String title,
            String supplyType,
            String regionName,
            String bjdCode,
            LocalDate applyStart,
            LocalDate applyEnd,
            LocalDate winnerAnnounceDate,
            LocalDate contractDate,
            String sourceName,
            String sourceUrl,
            Map<String, Object> summary,
            OffsetDateTime collectedAt,
            OffsetDateTime updatedAt,
            String providerCode,
            String presentationType,
            String recruitmentType,
            List<String> targetGroups,
            List<String> regions,
            LocalDate publishedDate,
            String noticeStatus,
            long siteCount,
            Long totalSupplyCount,
            Long minDepositWon,
            Long minMonthlyRentWon) {}
}
