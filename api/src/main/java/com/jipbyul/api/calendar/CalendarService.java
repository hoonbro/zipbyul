package com.jipbyul.api.calendar;

import com.jipbyul.api.calendar.dto.CalendarItemDto;
import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.common.Times;
import com.jipbyul.api.region.domain.RegionScope;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Service;

@Service
public class CalendarService {

    private final JdbcClient jdbcClient;

    public CalendarService(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<CalendarItemDto> find(LocalDate from, LocalDate to, List<String> eventTypes, String region,
            RegionScope scope, UUID anonymousId) {
        if (from.isAfter(to)) {
            throw new ApiException(ErrorCode.INVALID_DATE_RANGE, "from은 to보다 이전이어야 합니다.");
        }
        boolean hasRegion = region != null && !region.isBlank();
        if (hasRegion) {
            requireRegion(region);
            scope = null;   // region이 오면 scope 무시(계약: 배타)
        }
        if (scope == RegionScope.WATCH && anonymousId == null) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "scope=WATCH에는 X-Anonymous-Id가 필요합니다.");
        }

        StringBuilder sql = new StringBuilder("""
                SELECT ci.id, ci.ref_type, ci.ref_id, ci.event_type, ci.gu_name, ci.event_date,
                       COALESCE(ha.title, pe.title) AS title,
                       ha.supply_type, ha.price_cap_yn,
                       COALESCE(ha.source_url, pe.source_url, sr.base_url) AS source_url,
                       sr.name AS source_name
                FROM calendar_items ci
                LEFT JOIN housing_announcements ha
                       ON ci.ref_type = 'ANNOUNCEMENT' AND ha.id = ci.ref_id
                LEFT JOIN policy_events pe
                       ON ci.ref_type = 'POLICY' AND pe.id = ci.ref_id
                LEFT JOIN source_registry sr ON sr.source_code = COALESCE(ha.source_code, pe.source_code)
                WHERE ci.event_date BETWEEN :from AND :to
                  AND (ci.ref_type <> 'ANNOUNCEMENT' OR ha.is_displayable)
                """);
        if (!eventTypes.isEmpty()) {
            sql.append(" AND ci.event_type IN (:eventTypes)");
        }
        if (hasRegion) {
            sql.append(" AND (ci.gu_name = :region OR EXISTS (SELECT 1 FROM announcement_region ar "
                    + "WHERE ar.announcement_id=ha.id AND ar.gu_name=:region))");
        }
        if (scope != null && scope != RegionScope.ALL) {
            sql.append(scopeCondition(scope, "ci.gu_name"));
        }
        sql.append(" ORDER BY ci.event_date, ci.event_type");

        StatementSpec spec = jdbcClient.sql(sql.toString()).param("from", from).param("to", to);
        if (!eventTypes.isEmpty()) {
            spec = spec.param("eventTypes", eventTypes);
        }
        if (hasRegion) {
            spec = spec.param("region", region);
        }
        if (scope == RegionScope.SEOUL || scope == RegionScope.GYEONGGI) {
            spec = spec.param("scopeSido", sidoCode(scope));
        } else if (scope == RegionScope.WATCH) {
            spec = spec.param("scopeAnonId", anonymousId);
        }

        LocalDate today = Times.today();
        List<CalendarItemDto> items = spec.query((rs, n) -> {
            LocalDate eventDate = rs.getObject("event_date", LocalDate.class);
            String refType = rs.getString("ref_type");
            String supplyType = rs.getString("supply_type");
            return new CalendarItemDto(
                    rs.getLong("id"),
                    refType,
                    rs.getLong("ref_id"),
                    rs.getString("event_type"),
                    rs.getString("gu_name"),
                    eventDate,
                    ChronoUnit.DAYS.between(today, eventDate),
                    rs.getString("title"),
                    supplyType,
                    rs.getString("source_name"),
                    rs.getString("source_url"),
                    null,
                    "ANNOUNCEMENT".equals(refType)
                            ? rs.getObject("price_cap_yn", Boolean.class)
                            : null,
                    "ANNOUNCEMENT".equals(refType)
                            ? Boolean.valueOf("UNRANKED".equals(supplyType))
                            : null,
                    null);
        }).list();

        // W4/M5 기준금리 카드 「현재 N%」 — 최신 BASE_RATE 스냅샷을 RATE_DECISION 행에 부착
        if (items.stream().anyMatch(it -> "RATE_DECISION".equals(it.eventType()))) {
            Double rate = jdbcClient.sql("""
                    SELECT value FROM market_index_snapshots
                    WHERE index_code = 'BASE_RATE'
                    ORDER BY base_month DESC LIMIT 1
                    """)
                    .query(Double.class)
                    .optional()
                    .orElse(null);
            if (rate != null) {
                items = items.stream()
                        .map(it -> "RATE_DECISION".equals(it.eventType()) ? it.withCurrentRate(rate) : it)
                        .toList();
            }
        }

        return items;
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

    private static String scopeCondition(RegionScope scope, String column) {
        if (scope == RegionScope.WATCH) {
            return " AND (" + column + " IS NULL OR " + column
                    + " IN (SELECT gu_name FROM user_watch_regions"
                    + " WHERE anonymous_id = :scopeAnonId))";
        }
        return " AND " + column
                + " IN (SELECT gu_name FROM region_code"
                + " WHERE sido_code = :scopeSido AND dong_name IS NULL)";
    }

    private static String sidoCode(RegionScope scope) {
        return scope == RegionScope.SEOUL ? "11" : "41";
    }
}
