package com.jipbyul.api.announcement;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.announcement.dto.AnnouncementDetail;
import com.jipbyul.api.announcement.dto.AnnouncementListResponse;
import com.jipbyul.api.announcement.dto.AnnouncementSummary;
import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.common.Times;
import com.jipbyul.api.margin.SafetyMarginService;
import com.jipbyul.api.margin.dto.AnnouncementMargin;
import com.jipbyul.api.margin.dto.UnitMargin;
import com.jipbyul.api.region.RegionScope;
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
                   ha.source_url, sr.name AS source_name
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

        String filter = " WHERE 1 = 1"
                + (!regions.isEmpty() ? " AND ha.gu_name IN (:regions)" : "")
                + (scope != null ? scope.condition("ha.gu_name") : "")
                + (!supplyTypes.isEmpty() ? " AND ha.supply_type IN (:supplyTypes)" : "")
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
        return jdbcClient.sql("""
                SELECT ha.id, ha.pblanc_no, ha.title, ha.supply_type, ha.gu_name, ha.bjd_code,
                       ha.apply_start, ha.apply_end, ha.winner_announce_date, ha.contract_date,
                       ha.source_url, ha.summary_json, ha.collected_at, ha.updated_at,
                       sr.name AS source_name
                FROM housing_announcements ha
                JOIN source_registry sr ON sr.source_code = ha.source_code
                WHERE ha.id = :id
                """)
                .param("id", id)
                .query((rs, n) -> new AnnouncementDetail(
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
                        margin))
                .optional()
                .orElseThrow(() -> new ApiException(ErrorCode.ANNOUNCEMENT_NOT_FOUND));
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
                null, null, null, null);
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

    private StatementSpec bindFilters(StatementSpec spec, AnnouncementFilter f, List<String> regions,
            RegionScope scope, UUID anonymousId, List<String> supplyTypes) {
        if (!regions.isEmpty()) {
            spec = spec.param("regions", regions);
        }
        if (scope == RegionScope.SEOUL || scope == RegionScope.GYEONGGI) {
            spec = spec.param("scopeSido", scope.sidoCode());
        } else if (scope == RegionScope.WATCH) {
            spec = spec.param("scopeAnonId", anonymousId);
        }
        if (!supplyTypes.isEmpty()) {
            spec = spec.param("supplyTypes", supplyTypes);
        }
        if (f.status() != null || f.deadlineWithin() != null) {
            spec = spec.param("today", Times.today());
        }
        if (f.deadlineWithin() != null) {
            spec = spec.param("deadlineDate", Times.today().plusDays(f.deadlineWithin()));
        }
        return spec;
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
}
