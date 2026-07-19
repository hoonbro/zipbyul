package com.jipbyul.api.transaction;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.common.Times;
import com.jipbyul.api.region.domain.RegionScope;
import com.jipbyul.api.transaction.application.api.RecentTransactionsResponse;
import com.jipbyul.api.transaction.application.api.RecentTransactionsResponse.Item;
import com.jipbyul.api.transaction.application.api.TransactionQuery;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class TransactionService implements TransactionQuery {

    public static final String NOTICE =
            "실거래가는 신고 후 등록되므로 최근 1~2주 데이터는 불완전할 수 있습니다.";

    /** prev = 같은 단지·유형·유사 면적(±5㎡)의 직전 거래 — 「직전 +0.5억」 표기용(W1/W5/M6). */
    private static final String SELECT_PREFIX = """
            SELECT t.id, t.gu_name, t.dong_name, t.complex_name, t.trade_type,
                   t.area_m2, t.floor, t.price_manwon, t.contract_date, t.contract_month,
                   t.first_seen_at, sr.name AS source_name,
                   t.build_year, t.registered_at, t.building_dong, t.dealing_type,
                   t.jibun, t.land_area_m2, t.monthly_rent_manwon,
                   prev.price_manwon AS prev_price_manwon,
                   prev.monthly_rent_manwon AS prev_monthly_rent_manwon
            FROM real_estate_transactions t
            JOIN source_registry sr ON sr.source_code = t.source_code
            LEFT JOIN LATERAL (
                SELECT p.price_manwon, p.monthly_rent_manwon
                FROM real_estate_transactions p
                WHERE t.complex_name IS NOT NULL AND t.price_manwon IS NOT NULL
                  AND p.cancelled = false
                  AND p.gu_name = t.gu_name
                  AND p.complex_name = t.complex_name
                  AND p.trade_type = t.trade_type
                  AND p.price_manwon IS NOT NULL
                  AND (t.area_m2 IS NULL OR p.area_m2 BETWEEN t.area_m2 - 5 AND t.area_m2 + 5)
                  AND (p.contract_date < t.contract_date
                       OR (p.contract_date = t.contract_date AND p.id < t.id))
                ORDER BY p.contract_date DESC, p.id DESC
                LIMIT 1
            ) prev ON true
            """;

    private final JdbcClient jdbcClient;

    public TransactionService(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    private static final java.util.Set<String> TRADE_TYPES =
            java.util.Set.of("SALE", "JEONSE", "MONTHLY", "PRESALE");
    private static final java.util.Set<String> PROPERTY_TYPES =
            java.util.Set.of("APARTMENT", "OFFICETEL", "MULTI_FAMILY");

    public RecentTransactionsResponse recent(TransactionFilter f, int limit) {
        return recent(f, null, limit);
    }

    public RecentTransactionsResponse recent(TransactionFilter f, UUID anonymousId, int limit) {
        validateFilters(f);
        boolean multiRegion = f.bjdCodes() != null && !f.bjdCodes().isEmpty();
        String region = f.region();
        String dong = f.dong();
        if (!multiRegion) {
            if (f.bjdCode() != null && !f.bjdCode().isBlank()) {
                Region resolved = resolveBjd(f.bjdCode());
                region = resolved.guName();
                if (resolved.dongName() != null) {
                    dong = resolved.dongName();   // 동 레벨 코드면 동까지 좁힘
                }
            } else if (region != null && !region.isBlank()) {
                requireRegion(region);
            }
        }

        StringBuilder sql = new StringBuilder(" WHERE t.cancelled = false");
        Map<String, Object> params = new HashMap<>();

        if (multiRegion) {
            List<String> conditions = new ArrayList<>();
            int i = 0;
            for (String code : f.bjdCodes()) {
                Region resolved = resolveBjd(code);
                if (resolved.dongName() != null) {
                    conditions.add("(t.gu_name = :mrGu" + i + " AND t.dong_name = :mrDong" + i + ")");
                    params.put("mrDong" + i, resolved.dongName());
                } else {
                    conditions.add("t.gu_name = :mrGu" + i);
                }
                params.put("mrGu" + i, resolved.guName());
                i++;
            }
            sql.append(" AND (").append(String.join(" OR ", conditions)).append(")");
        } else if (region == null || region.isBlank()) {
            RegionScope scope = f.scope();
            if (scope != null && scope != RegionScope.ALL) {
                if (scope == RegionScope.WATCH) {
                    if (anonymousId == null) {
                        throw new ApiException(ErrorCode.UNAUTHORIZED, "scope=WATCH에는 X-Anonymous-Id가 필요합니다.");
                    }
                    params.put("scopeAnonId", anonymousId);
                } else {
                    params.put("scopeSido", sidoCode(scope));
                }
                sql.append(scopeCondition(scope, "t.gu_name"));
            }
        }
        if (!multiRegion && region != null && !region.isBlank()) {
            sql.append(" AND t.gu_name = :region");
            params.put("region", region);
        }
        if (!multiRegion && dong != null && !dong.isBlank()) {
            sql.append(" AND t.dong_name = :dong");
            params.put("dong", dong);
        }
        if (f.tradeType() != null && !f.tradeType().isBlank()) {
            if (!TRADE_TYPES.contains(f.tradeType())) {
                throw new ApiException(ErrorCode.INVALID_ENUM, "지원하지 않는 거래유형입니다: " + f.tradeType());
            }
            sql.append(" AND t.trade_type = :tradeType");
            params.put("tradeType", f.tradeType());
        }
        boolean filtersByHousehold =
                f.householdCountMin() != null || f.householdCountMax() != null;
        if (f.propertyTypes() != null && !f.propertyTypes().isEmpty()) {
            if (filtersByHousehold) {
                // 세대수는 K-apt 아파트 데이터에만 존재하므로 APARTMENT 조건은 아래에서 충족된다.
                // 모순되는 직접 API 요청만 빈 결과로 제한하고 중복 CASE 조건은 추가하지 않는다.
                if (!f.propertyTypes().contains("APARTMENT")) {
                    sql.append(" AND 1=0");
                }
            } else {
                sql.append("""
                         AND CASE
                           WHEN t.source_code LIKE 'MOLIT_APT_%' THEN 'APARTMENT'
                           WHEN t.source_code LIKE 'MOLIT_OFFI_%' THEN 'OFFICETEL'
                           WHEN t.source_code LIKE 'MOLIT_VILLA_%' THEN 'MULTI_FAMILY'
                         END IN (:propertyTypes)
                        """);
                params.put("propertyTypes", f.propertyTypes());
            }
        }
        if (filtersByHousehold) {
            sql.append("""
                     AND t.source_code LIKE 'MOLIT_APT_%'
                     AND EXISTS (
                       SELECT 1
                       FROM housing_complex hc
                       WHERE hc.gu_name=t.gu_name
                         AND hc.complex_norm=regexp_replace(
                           t.complex_name, '[[:space:]()0-9차]', '', 'g')
                    """);
            if (f.householdCountMin() != null) {
                sql.append(" AND hc.household_count >= :householdCountMin");
                params.put("householdCountMin", f.householdCountMin());
            }
            if (f.householdCountMax() != null) {
                sql.append(" AND hc.household_count <= :householdCountMax");
                params.put("householdCountMax", f.householdCountMax());
            }
            sql.append(")");
        }
        if (f.areaMin() != null) {
            sql.append(" AND t.area_m2 >= :areaMin");
            params.put("areaMin", f.areaMin());
        }
        if (f.areaMax() != null) {
            sql.append(" AND t.area_m2 < :areaMax");
            params.put("areaMax", f.areaMax());
        }
        if (f.priceMin() != null) {
            sql.append(" AND t.price_manwon >= :priceMin");
            params.put("priceMin", f.priceMin());
        }
        if (f.priceMax() != null) {
            sql.append(" AND t.price_manwon <= :priceMax");
            params.put("priceMax", f.priceMax());
        }
        if (f.floorMin() != null) {
            sql.append(" AND t.floor >= :floorMin");
            params.put("floorMin", f.floorMin());
        }
        if (f.floorMax() != null) {
            sql.append(" AND t.floor <= :floorMax");
            params.put("floorMax", f.floorMax());
        }
        if (f.buildYearMin() != null) {
            sql.append(" AND t.build_year >= :buildYearMin");
            params.put("buildYearMin", f.buildYearMin());
        }
        if (f.buildYearMax() != null) {
            sql.append(" AND t.build_year <= :buildYearMax");
            params.put("buildYearMax", f.buildYearMax());
        }
        if (f.contractFrom() != null) {
            sql.append(" AND t.contract_date >= :contractFrom");
            params.put("contractFrom", f.contractFrom());
        }
        if (f.contractTo() != null) {
            sql.append(" AND t.contract_date <= :contractTo");
            params.put("contractTo", f.contractTo());
        }
        if (f.recentDays() != null) {
            sql.append(" AND t.first_seen_at >= :firstSeenFrom");
            params.put("firstSeenFrom",
                    Times.today().minusDays(f.recentDays()).atStartOfDay(Times.KST).toOffsetDateTime());
        }
        if (f.rentMin() != null) {
            sql.append(" AND t.monthly_rent_manwon >= :rentMin");
            params.put("rentMin", f.rentMin());
        }
        if (f.rentMax() != null) {
            sql.append(" AND t.monthly_rent_manwon <= :rentMax");
            params.put("rentMax", f.rentMax());
        }
        String where = sql.toString();
        long totalCount = jdbcClient.sql("SELECT count(*) FROM real_estate_transactions t" + where)
                .params(params)
                .query(Long.class)
                .single();

        params.put("limit", limit);
        // 환산 정렬(F8/F11) — 환산보증금 = 보증금 + 월세×100(관행 환산율) 내림차순
        String orderBy = Boolean.TRUE.equals(f.sortConverted())
                ? " ORDER BY COALESCE(t.price_manwon, 0) + COALESCE(t.monthly_rent_manwon, 0) * 100 DESC, t.first_seen_at DESC"
                : " ORDER BY t.first_seen_at DESC";
        List<Item> items = jdbcClient
                .sql(SELECT_PREFIX + where + orderBy + " LIMIT :limit")
                .params(params)
                .query(this::mapItem)
                .list();
        return new RecentTransactionsResponse(items, totalCount, NOTICE);
    }

    private static void validateFilters(TransactionFilter filter) {
        if (filter.propertyTypes() != null) {
            String invalid = filter.propertyTypes().stream()
                    .filter(type -> !PROPERTY_TYPES.contains(type))
                    .findFirst()
                    .orElse(null);
            if (invalid != null) {
                throw new ApiException(
                        ErrorCode.INVALID_ENUM, "지원하지 않는 매물유형입니다: " + invalid);
            }
        }
        Long min = filter.householdCountMin();
        Long max = filter.householdCountMax();
        if ((min != null && min < 0)
                || (max != null && max < 0)
                || (min != null && max != null && min > max)) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "세대수 범위를 확인해 주세요.");
        }
    }

    /** 특정 단지(complex_norm)의 최근 거래. complex_norm 규칙은 V10 인덱스와 동일. */
    @Override
    public List<Item> recentByComplex(String guName, String complexNorm, int limit) {
        return jdbcClient.sql(SELECT_PREFIX
                + " WHERE t.gu_name = :gu"
                + " AND t.cancelled = false"
                + " AND regexp_replace(t.complex_name, '[[:space:]()0-9차]', '', 'g') = :norm"
                + " ORDER BY t.first_seen_at DESC LIMIT :limit")
                .param("gu", guName)
                .param("norm", complexNorm)
                .param("limit", limit)
                .query(this::mapItem)
                .list();
    }

    /** 여러 자치구의 최근 등록 실거래 (홈 피드용). 빈 목록이면 전체 기준. */
    @Override
    public List<Item> recentByRegions(Collection<String> guNames, int limit) {
        if (guNames == null || guNames.isEmpty()) {
            return recent(TransactionFilter.empty(), limit).items();
        }
        String literal = "{" + String.join(",", guNames) + "}";
        return jdbcClient.sql(SELECT_PREFIX
                + " WHERE t.cancelled = false"
                + " AND t.gu_name = ANY(:gus::varchar[]) ORDER BY t.first_seen_at DESC LIMIT :limit")
                .param("gus", literal)
                .param("limit", limit)
                .query(this::mapItem)
                .list();
    }

    private Item mapItem(ResultSet rs, int rowNum) throws SQLException {
        long priceManwon = rs.getLong("price_manwon");
        boolean priceNull = rs.wasNull();
        int buildYear = rs.getInt("build_year");
        boolean buildYearNull = rs.wasNull();
        long monthlyRent = rs.getLong("monthly_rent_manwon");
        boolean monthlyRentNull = rs.wasNull();
        long prevPrice = rs.getLong("prev_price_manwon");
        boolean prevPriceNull = rs.wasNull();
        long prevMonthlyRent = rs.getLong("prev_monthly_rent_manwon");
        boolean prevMonthlyRentNull = rs.wasNull();
        return new Item(
                rs.getLong("id"),
                rs.getString("gu_name"),
                rs.getString("dong_name"),
                rs.getString("complex_name"),
                rs.getString("trade_type"),
                rs.getBigDecimal("area_m2"),
                (Integer) rs.getObject("floor"),
                priceNull ? null : priceManwon,
                priceNull ? null : priceText(priceManwon),
                rs.getObject("contract_date", LocalDate.class),
                rs.getString("contract_month"),
                rs.getObject("first_seen_at", OffsetDateTime.class),
                rs.getString("source_name"),
                buildYearNull ? null : buildYear,
                rs.getObject("registered_at", LocalDate.class),
                rs.getString("building_dong"),
                rs.getString("dealing_type"),
                rs.getString("jibun"),
                rs.getBigDecimal("land_area_m2"),
                monthlyRentNull ? null : monthlyRent,
                prevPriceNull ? null : prevPrice,
                prevMonthlyRentNull ? null : prevMonthlyRent);
    }

    private Region resolveBjd(String bjdCode) {
        return jdbcClient.sql("SELECT gu_name, dong_name FROM region_code WHERE bjd_code = :bjd")
                .param("bjd", bjdCode)
                .query((rs, n) -> new Region(rs.getString("gu_name"), rs.getString("dong_name")))
                .optional()
                .orElseThrow(() -> new ApiException(ErrorCode.INVALID_REGION,
                        "지원하지 않는 법정동코드입니다: " + bjdCode));
    }

    private record Region(String guName, String dongName) {}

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

    /** 만원 단위 금액을 사람이 읽는 문자열로. 1억 이상은 억 단위, 그 미만은 만원. */
    private String priceText(long manwon) {
        if (manwon >= 10000) {
            double eok = manwon / 10000.0;
            String value = eok == Math.floor(eok)
                    ? String.valueOf((long) eok)
                    : new BigDecimal(eok).setScale(1, java.math.RoundingMode.HALF_UP).toPlainString();
            return value + "억";
        }
        return String.format("%,d만", manwon);
    }
}
