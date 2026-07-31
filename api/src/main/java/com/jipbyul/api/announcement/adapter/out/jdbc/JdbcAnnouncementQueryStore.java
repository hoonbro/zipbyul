package com.jipbyul.api.announcement.adapter.out.jdbc;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.announcement.application.api.AnnouncementQuery;
import com.jipbyul.api.announcement.application.port.out.AnnouncementQueryStore;
import com.jipbyul.api.announcement.application.api.AnnouncementAttachment;
import com.jipbyul.api.announcement.application.api.AnnouncementDetail;
import com.jipbyul.api.announcement.application.api.AnnouncementEligibility;
import com.jipbyul.api.announcement.application.api.AnnouncementOffering;
import com.jipbyul.api.announcement.application.api.AnnouncementSchedule;
import com.jipbyul.api.announcement.application.api.AnnouncementSite;
import com.jipbyul.api.announcement.application.api.AnnouncementSummary;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAnnouncementQueryStore implements AnnouncementQueryStore {

    private static final String TOTAL_SUPPLY_COUNT_SQL = """
            COALESCE(
                (SELECT sum(ao.supply_count) FROM announcement_site ast
                 JOIN announcement_offering ao ON ao.site_id=ast.id
                 WHERE ast.announcement_id=ha.id),
                (SELECT sum(au.supply_count) FROM announcement_unit au
                 WHERE au.announcement_id=ha.id)
            )
            """;
    private static final String SELECT_SQL = """
            SELECT ha.id, ha.pblanc_no, ha.title, ha.supply_type, ha.gu_name,
                   ha.apply_start, ha.apply_end, ha.winner_announce_date,
                   ha.source_url, sr.name AS source_name,
                   ha.price_cap_yn,
                   ha.source_code AS provider_code, ha.presentation_type,
                   ha.recruitment_type, ha.target_groups, ha.published_date,
                   ha.notice_status,
                   COALESCE((SELECT array_agg(ar.gu_name ORDER BY ar.is_primary DESC, ar.gu_name)
                             FROM announcement_region ar WHERE ar.announcement_id=ha.id),
                            ARRAY[]::varchar[]) AS regions,
                   (SELECT count(*) FROM announcement_site ast
                    WHERE ast.announcement_id=ha.id) AS site_count,
                   %s AS total_supply_count,
                   (SELECT min(ao.deposit_min_won) FROM announcement_site ast
                    JOIN announcement_offering ao ON ao.site_id=ast.id
                    WHERE ast.announcement_id=ha.id) AS min_deposit_won,
                   (SELECT min(ao.monthly_rent_min_won) FROM announcement_site ast
                    JOIN announcement_offering ao ON ao.site_id=ast.id
                    WHERE ast.announcement_id=ha.id) AS min_monthly_rent_won
            FROM housing_announcements ha
            JOIN source_registry sr ON sr.source_code = ha.source_code
            """.formatted(TOTAL_SUPPLY_COUNT_SQL);
    private static final String ORDER_SQL =
            " ORDER BY ha.apply_end ASC NULLS LAST, ha.id ASC";

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public JdbcAnnouncementQueryStore(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<AnnouncementSummary> find(AnnouncementQuery query, int limit, long offset) {
        return bindFilters(
                        jdbcClient.sql(SELECT_SQL + filter(query) + ORDER_SQL
                                + " LIMIT :limit OFFSET :offset"),
                        query)
                .param("limit", limit)
                .param("offset", offset)
                .query(this::mapSummary)
                .list();
    }

    @Override
    public long count(AnnouncementQuery query) {
        return bindFilters(
                        jdbcClient.sql("SELECT count(*) FROM housing_announcements ha"
                                + filter(query)),
                        query)
                .query(Long.class)
                .single();
    }

    @Override
    public Optional<AnnouncementDetail> detail(long id) {
        return jdbcClient.sql("""
                SELECT ha.id, ha.pblanc_no, ha.title, ha.supply_type, ha.gu_name, ha.bjd_code,
                       ha.dong_name,
                       ha.apply_start, ha.apply_end, ha.winner_announce_date, ha.contract_date,
                       ha.source_url, ha.summary_json, ha.collected_at, ha.updated_at,
                       ha.price_cap_yn,
                       sr.name AS source_name, ha.source_code AS provider_code,
                       ha.presentation_type, ha.recruitment_type, ha.target_groups,
                       ha.published_date, ha.notice_status,
                       COALESCE((SELECT array_agg(ar.gu_name ORDER BY ar.is_primary DESC, ar.gu_name)
                                 FROM announcement_region ar WHERE ar.announcement_id=ha.id),
                                ARRAY[]::varchar[]) AS regions,
                       (SELECT count(*) FROM announcement_site ast
                        WHERE ast.announcement_id=ha.id) AS site_count,
                       %s AS total_supply_count,
                       (SELECT min(ao.deposit_min_won) FROM announcement_site ast
                        JOIN announcement_offering ao ON ao.site_id=ast.id
                        WHERE ast.announcement_id=ha.id) AS min_deposit_won,
                       (SELECT min(ao.monthly_rent_min_won) FROM announcement_site ast
                        JOIN announcement_offering ao ON ao.site_id=ast.id
                        WHERE ast.announcement_id=ha.id) AS min_monthly_rent_won
                FROM housing_announcements ha
                JOIN source_registry sr ON sr.source_code = ha.source_code
                WHERE ha.id = :id AND ha.is_displayable = true
                """.formatted(TOTAL_SUPPLY_COUNT_SQL))
                .param("id", id)
                .query((rs, rowNum) -> mapDetail(rs, id))
                .optional();
    }

    @Override
    public boolean regionExists(String guName) {
        return jdbcClient.sql("SELECT EXISTS(SELECT 1 FROM region_code WHERE gu_name = :gu)")
                .param("gu", guName)
                .query(Boolean.class)
                .single();
    }

    private String filter(AnnouncementQuery query) {
        return " WHERE ha.is_displayable = true"
                + (!query.regions().isEmpty()
                        ? " AND (ha.gu_name IN (:regions) OR EXISTS "
                                + "(SELECT 1 FROM announcement_region ar "
                                + "WHERE ar.announcement_id=ha.id AND ar.gu_name IN (:regions)))"
                        : "")
                + scopeCondition(query.scope())
                + (!query.supplyTypes().isEmpty()
                        ? " AND ha.supply_type IN (:supplyTypes)"
                        : "")
                + (hasText(query.providerCode())
                        ? " AND ha.source_code=:providerCode"
                        : "")
                + (hasText(query.presentationType())
                        ? " AND ha.presentation_type=:presentationType"
                        : "")
                + (hasText(query.recruitmentType())
                        ? " AND ha.recruitment_type=:recruitmentType"
                        : "")
                + (query.targetGroups() != null && !query.targetGroups().isEmpty()
                        ? " AND EXISTS (SELECT 1 FROM unnest(ha.target_groups) tg "
                                + "WHERE tg IN (:targetGroups))"
                        : "")
                + (query.supplyCountMin() != null
                        ? " AND " + TOTAL_SUPPLY_COUNT_SQL + " >= :supplyCountMin"
                        : "")
                + (query.supplyCountMax() != null
                        ? " AND " + TOTAL_SUPPLY_COUNT_SQL + " <= :supplyCountMax"
                        : "")
                + statusCondition(query.status())
                + (query.deadlineWithin() != null
                        ? " AND ha.apply_end >= :today AND ha.apply_end <= :deadlineDate"
                        : "");
    }

    private String scopeCondition(AnnouncementQuery.Scope scope) {
        if (scope == null || scope == AnnouncementQuery.Scope.ALL) {
            return "";
        }
        if (scope == AnnouncementQuery.Scope.WATCH) {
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

    private String statusCondition(AnnouncementQuery.Status status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case OPEN -> " AND (ha.apply_start IS NULL OR ha.apply_start <= :today)"
                    + " AND ha.apply_end >= :today";
            case UPCOMING -> " AND ha.apply_start > :today";
            case CLOSED -> " AND ha.apply_end < :today";
        };
    }

    private StatementSpec bindFilters(StatementSpec spec, AnnouncementQuery query) {
        if (!query.regions().isEmpty()) {
            spec = spec.param("regions", query.regions());
        }
        if (query.scope() == AnnouncementQuery.Scope.SEOUL
                || query.scope() == AnnouncementQuery.Scope.GYEONGGI) {
            boolean seoul = query.scope() == AnnouncementQuery.Scope.SEOUL;
            spec = spec.param("scopeSido", seoul ? "11" : "41");
            spec = spec.param("scopeSidoName", seoul ? "서울%" : "경기%");
        } else if (query.scope() == AnnouncementQuery.Scope.WATCH) {
            spec = spec.param("scopeAnonId", query.anonymousId());
        }
        if (!query.supplyTypes().isEmpty()) {
            spec = spec.param("supplyTypes", query.supplyTypes());
        }
        if (hasText(query.providerCode())) {
            spec = spec.param("providerCode", query.providerCode());
        }
        if (hasText(query.presentationType())) {
            spec = spec.param("presentationType", query.presentationType());
        }
        if (hasText(query.recruitmentType())) {
            spec = spec.param("recruitmentType", query.recruitmentType());
        }
        if (query.targetGroups() != null && !query.targetGroups().isEmpty()) {
            spec = spec.param("targetGroups", query.targetGroups());
        }
        if (query.supplyCountMin() != null) {
            spec = spec.param("supplyCountMin", query.supplyCountMin());
        }
        if (query.supplyCountMax() != null) {
            spec = spec.param("supplyCountMax", query.supplyCountMax());
        }
        if (query.status() != null || query.deadlineWithin() != null) {
            spec = spec.param("today", query.today());
        }
        if (query.deadlineWithin() != null) {
            spec = spec.param(
                    "deadlineDate", query.today().plusDays(query.deadlineWithin()));
        }
        return spec;
    }

    private AnnouncementSummary mapSummary(ResultSet rs, int rowNum) throws SQLException {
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
                null,
                null,
                null,
                rs.getObject("price_cap_yn", Boolean.class),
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

    private AnnouncementDetail mapDetail(ResultSet rs, long announcementId) throws SQLException {
        return new AnnouncementDetail(
                rs.getLong("id"),
                rs.getString("pblanc_no"),
                rs.getString("title"),
                rs.getString("supply_type"),
                rs.getString("gu_name"),
                rs.getString("bjd_code"),
                rs.getString("dong_name"),
                rs.getObject("apply_start", LocalDate.class),
                rs.getObject("apply_end", LocalDate.class),
                rs.getObject("winner_announce_date", LocalDate.class),
                rs.getObject("contract_date", LocalDate.class),
                rs.getString("source_name"),
                rs.getString("source_url"),
                null,
                null,
                null,
                rs.getObject("price_cap_yn", Boolean.class),
                parseJson(rs.getString("summary_json")),
                rs.getObject("collected_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class),
                null,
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
                rs.getObject("min_monthly_rent_won", Long.class),
                loadSchedules(announcementId),
                loadSites(announcementId),
                loadUnitAreas(announcementId),
                loadAttachments(announcementId),
                loadEligibilities(announcementId),
                null);
    }

    /**
     * 공고의 전용면적 목록(오름차순, 중복 제거).
     *
     * <p>청약홈 분양·무순위 공고는 주택형이 announcement_unit에만 있고 announcement_site는
     * 비어 있다(LH 공고 전용). 면적대 기준 실거래 조회가 이 목록을 쓴다.
     */
    private List<java.math.BigDecimal> loadUnitAreas(long announcementId) {
        return jdbcClient.sql("""
                SELECT DISTINCT area_m2 FROM announcement_unit
                WHERE announcement_id=:id AND area_m2 IS NOT NULL
                ORDER BY area_m2
                """)
                .param("id", announcementId)
                .query((rs, rowNum) -> rs.getBigDecimal("area_m2"))
                .list();
    }

    private List<AnnouncementSchedule> loadSchedules(long announcementId) {
        return jdbcClient.sql("""
                SELECT announcement_schedule_type, starts_at, ends_at, label
                FROM announcement_schedule
                WHERE announcement_id=:id
                ORDER BY starts_at NULLS LAST, id
                """)
                .param("id", announcementId)
                .query((rs, rowNum) -> new AnnouncementSchedule(
                        rs.getString("announcement_schedule_type"),
                        rs.getObject("starts_at", OffsetDateTime.class),
                        rs.getObject("ends_at", OffsetDateTime.class),
                        rs.getString("label")))
                .list();
    }

    private List<AnnouncementSite> loadSites(long announcementId) {
        return jdbcClient.sql("""
                SELECT id, site_kind, name, address, gu_name, dong_name, complex_norm
                FROM announcement_site
                WHERE announcement_id=:id
                ORDER BY gu_name NULLS LAST, name NULLS LAST, id
                """)
                .param("id", announcementId)
                .query((rs, rowNum) -> {
                    long siteId = rs.getLong("id");
                    return new AnnouncementSite(
                            siteId,
                            rs.getString("site_kind"),
                            rs.getString("name"),
                            rs.getString("address"),
                            rs.getString("gu_name"),
                            rs.getString("dong_name"),
                            rs.getString("complex_norm"),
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
                .query((rs, rowNum) -> new AnnouncementOffering(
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
                .query((rs, rowNum) -> new AnnouncementAttachment(
                        rs.getLong("id"),
                        rs.getString("file_type"),
                        rs.getString("file_name"),
                        rs.getString("file_url")))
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
                .query((rs, rowNum) -> new AnnouncementEligibility(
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
        return Arrays.stream((Object[]) raw).map(String::valueOf).toList();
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

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
