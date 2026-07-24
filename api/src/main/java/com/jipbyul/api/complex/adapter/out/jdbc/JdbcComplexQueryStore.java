package com.jipbyul.api.complex.adapter.out.jdbc;

import com.jipbyul.api.complex.application.api.ComplexAnnouncementMatch;
import com.jipbyul.api.complex.application.api.ComplexDetail;
import com.jipbyul.api.complex.application.api.ComplexDetail.BandSummary;
import com.jipbyul.api.complex.application.api.ComplexDetail.TrendPoint;
import com.jipbyul.api.complex.application.api.ComplexSearchItem;
import com.jipbyul.api.complex.application.port.out.ComplexQueryStore;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcComplexQueryStore implements ComplexQueryStore {

    private static final String NORMALIZED_NAME =
            "regexp_replace(complex_name, '[[:space:]()0-9차]', '', 'g')";
    // 전용면적 ㎡ 기준 밴드 (85㎡ = 국민주택규모 경계). 프론트 bandOf()와 라벨·경계 일치 필수.
    private static final String AREA_BAND = """
            CASE WHEN area_m2 < 60  THEN '~60㎡'
                 WHEN area_m2 < 85  THEN '60~85㎡'
                 WHEN area_m2 < 135 THEN '85~135㎡'
                 ELSE '135㎡~' END""";

    private final JdbcClient jdbcClient;

    public JdbcComplexQueryStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public List<ComplexSearchItem> search(
            String guName, String term, String normalizedTerm, int limit) {
        return jdbcClient.sql("""
                SELECT complex_norm, display_name, gu_name, dong_name, build_year,
                       transaction_count AS tx_count, last_contract_date,
                       latest_sale_price_manwon AS latest_sale_price
                FROM housing_complex
                WHERE (:gu::varchar IS NULL OR gu_name=:gu::varchar)
                  AND (display_name ILIKE :like
                       OR (:hasNormalizedTerm AND complex_norm ILIKE :normalizedLike))
                ORDER BY CASE WHEN display_name ILIKE :prefix THEN 0 ELSE 1 END,
                         GREATEST(similarity(display_name, :term),
                                  similarity(complex_norm, :normalized)) DESC,
                         transaction_count DESC, last_contract_date DESC NULLS LAST
                LIMIT :limit
                """)
                .param("gu", guName, Types.VARCHAR)
                .param("like", "%" + term + "%")
                .param("hasNormalizedTerm", !normalizedTerm.isEmpty())
                .param("normalizedLike", "%" + normalizedTerm + "%")
                .param("prefix", term + "%")
                .param("term", term)
                .param("normalized", normalizedTerm)
                .param("limit", limit)
                .query(JdbcComplexQueryStore::mapSearchItem)
                .list();
    }

    @Override
    public List<ComplexSearchItem> suggest(
            String guName, String term, String normalizedTerm, int limit) {
        return jdbcClient.sql("""
                SELECT complex_norm, display_name, gu_name, dong_name, build_year,
                       transaction_count AS tx_count, last_contract_date,
                       latest_sale_price_manwon AS latest_sale_price
                FROM housing_complex
                WHERE (:gu::varchar IS NULL OR gu_name=:gu::varchar)
                  AND GREATEST(similarity(display_name, :term),
                               similarity(complex_norm, :normalized)) >= 0.2
                ORDER BY GREATEST(similarity(display_name, :term),
                                  similarity(complex_norm, :normalized)) DESC,
                         transaction_count DESC
                LIMIT :limit
                """)
                .param("gu", guName, Types.VARCHAR)
                .param("term", term)
                .param("normalized", normalizedTerm)
                .param("limit", limit)
                .query(JdbcComplexQueryStore::mapSearchItem)
                .list();
    }

    @Override
    public List<ComplexAnnouncementMatch> activeAnnouncements(
            List<String> complexNorms, LocalDate today) {
        if (complexNorms.isEmpty()) {
            return List.of();
        }
        String norms = "{" + complexNorms.stream().collect(Collectors.joining(",")) + "}";
        // 단지 → 진행중 공고 뱃지. 공고 헤더 직접 매칭(complex_norm, V10)에 더해
        // announcement_site 매칭(다단지, V48)을 union 해 대표 단지가 아닌 사이트에도 뱃지가 뜨게 한다.
        return jdbcClient.sql("""
                SELECT DISTINCT ON (complex_norm, gu_name)
                       complex_norm, gu_name, id, title, supply_type, apply_start, apply_end
                FROM (
                    SELECT complex_norm, gu_name, id, title, supply_type, apply_start, apply_end
                    FROM housing_announcements
                    WHERE is_displayable
                      AND complex_norm = ANY(:norms::varchar[])
                      AND apply_end >= :today
                    UNION ALL
                    SELECT s.complex_norm, s.gu_name, a.id, a.title, a.supply_type,
                           a.apply_start, a.apply_end
                    FROM announcement_site s
                    JOIN housing_announcements a ON a.id = s.announcement_id
                    WHERE a.is_displayable
                      AND s.complex_norm = ANY(:norms::varchar[])
                      AND a.apply_end >= :today
                ) matches
                ORDER BY complex_norm, gu_name, apply_end
                """)
                .param("norms", norms)
                .param("today", today)
                .query((rs, rowNum) -> new ComplexAnnouncementMatch(
                        rs.getString("complex_norm"),
                        rs.getString("gu_name"),
                        new ComplexSearchItem.ActiveAnnouncement(
                                rs.getLong("id"),
                                rs.getString("title"),
                                rs.getString("supply_type"),
                                rs.getObject("apply_start", LocalDate.class),
                                rs.getObject("apply_end", LocalDate.class))))
                .list();
    }

    /** 실거래 없는 단지의 fallback 표시 정보 — 매칭된 사이트에서 이름·법정동을 가져온다. */
    private SiteHeader loadSiteHeader(String guName, String complexNorm) {
        return jdbcClient.sql("""
                SELECT (array_agg(name ORDER BY id DESC) FILTER (WHERE name IS NOT NULL))[1]
                           AS name,
                       (array_agg(dong_name ORDER BY id DESC) FILTER (WHERE dong_name IS NOT NULL))[1]
                           AS dong_name
                FROM announcement_site
                WHERE gu_name = :gu AND complex_norm = :norm
                """)
                .param("gu", guName)
                .param("norm", complexNorm)
                .query((rs, rowNum) -> new SiteHeader(rs.getString("name"), rs.getString("dong_name")))
                .optional()
                .orElse(null);
    }

    /** 단지 상세의 진행중·예정 공고 목록 — announcement_site 매칭(V48), 마감 임박순. */
    private List<ComplexSearchItem.ActiveAnnouncement> loadAnnouncements(
            String guName, String complexNorm, LocalDate today) {
        return jdbcClient.sql("""
                SELECT a.id, a.title, a.supply_type, a.apply_start, a.apply_end
                FROM announcement_site s
                JOIN housing_announcements a ON a.id = s.announcement_id
                WHERE s.gu_name = :gu AND s.complex_norm = :norm
                  AND a.is_displayable
                  AND (a.apply_end IS NULL OR a.apply_end >= :today)
                GROUP BY a.id, a.title, a.supply_type, a.apply_start, a.apply_end
                ORDER BY a.apply_end ASC NULLS LAST, a.id
                """)
                .param("gu", guName)
                .param("norm", complexNorm)
                .param("today", today)
                .query((rs, rowNum) -> new ComplexSearchItem.ActiveAnnouncement(
                        rs.getLong("id"),
                        rs.getString("title"),
                        rs.getString("supply_type"),
                        rs.getObject("apply_start", LocalDate.class),
                        rs.getObject("apply_end", LocalDate.class)))
                .list();
    }

    @Override
    public Optional<ComplexDetail> detail(
            String guName,
            String complexNorm,
            LocalDate today,
            int trendMonths,
            int summaryMonths) {
        Header header = loadHeader(guName, complexNorm, today.minusMonths(summaryMonths));
        List<ComplexSearchItem.ActiveAnnouncement> announcements =
                loadAnnouncements(guName, complexNorm, today);
        if (header.count() == 0 || header.displayName() == null) {
            // 실거래가 없어도 진행중 공고로 매칭된 단지(신축 행복주택 등)는 최소 상세를 제공한다.
            // 표시명은 실거래 대신 매칭된 announcement_site에서 가져온다.
            if (announcements.isEmpty()) {
                return Optional.empty();
            }
            SiteHeader site = loadSiteHeader(guName, complexNorm);
            if (site == null || site.name() == null) {
                return Optional.empty();
            }
            return Optional.of(new ComplexDetail(
                    complexNorm, site.name(), guName, site.dongName(),
                    null, null, 0L, List.of(), List.of(), announcements, List.of()));
        }
        List<TrendPoint> saleTrend =
                loadSaleTrend(guName, complexNorm, today, trendMonths);
        List<BandSummary> bandSummary =
                loadBandSummary(guName, complexNorm, today, summaryMonths);
        return Optional.of(new ComplexDetail(
                complexNorm,
                header.displayName(),
                guName,
                header.dongName(),
                header.buildYear(),
                header.householdCount(),
                header.recentCount(),
                saleTrend,
                bandSummary,
                announcements,
                List.of()));
    }

    private Header loadHeader(String guName, String complexNorm, LocalDate recentSince) {
        return jdbcClient.sql(("""
                SELECT (array_agg(complex_name ORDER BY contract_date DESC, id DESC))[1]
                           AS display_name,
                       (array_agg(dong_name ORDER BY contract_date DESC, id DESC)
                           FILTER (WHERE dong_name IS NOT NULL))[1] AS dong_name,
                       (array_agg(build_year ORDER BY contract_date DESC, id DESC)
                           FILTER (WHERE build_year IS NOT NULL))[1] AS build_year,
                       (SELECT household_count FROM housing_complex hc
                        WHERE hc.gu_name = :gu AND hc.complex_norm = :norm) AS household_count,
                       count(*) AS total_count,
                       count(*) FILTER (WHERE contract_date >= :recentSince) AS recent_count
                FROM real_estate_transactions
                WHERE cancelled = false AND gu_name = :gu AND %s = :norm
                """).formatted(NORMALIZED_NAME))
                .param("gu", guName)
                .param("norm", complexNorm)
                .param("recentSince", recentSince)
                .query((rs, rowNum) -> new Header(
                        rs.getString("display_name"),
                        rs.getString("dong_name"),
                        (Integer) rs.getObject("build_year"),
                        (Integer) rs.getObject("household_count"),
                        rs.getLong("total_count"),
                        rs.getLong("recent_count")))
                .single();
    }

    private List<TrendPoint> loadSaleTrend(
            String guName, String complexNorm, LocalDate today, int trendMonths) {
        return jdbcClient.sql(("""
                SELECT %s AS band, contract_month AS month,
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY price_manwon)::bigint AS median,
                       count(*) AS transaction_count
                FROM real_estate_transactions
                WHERE cancelled = false AND gu_name = :gu AND %s = :norm
                  AND trade_type = 'SALE' AND price_manwon IS NOT NULL AND area_m2 IS NOT NULL
                  AND contract_date >= :since
                GROUP BY band, contract_month
                ORDER BY contract_month, band
                """).formatted(AREA_BAND, NORMALIZED_NAME))
                .param("gu", guName)
                .param("norm", complexNorm)
                .param("since", today.minusMonths(trendMonths).withDayOfMonth(1))
                .query((rs, rowNum) -> new TrendPoint(
                        rs.getString("band"),
                        rs.getString("month"),
                        rs.getLong("median"),
                        rs.getLong("transaction_count")))
                .list();
    }

    private List<BandSummary> loadBandSummary(
            String guName, String complexNorm, LocalDate today, int summaryMonths) {
        return jdbcClient.sql(("""
                SELECT band,
                       max(CASE WHEN trade_type = 'SALE'   THEN median END) AS sale_median,
                       max(CASE WHEN trade_type = 'JEONSE' THEN median END) AS jeonse_median,
                       sum(CASE WHEN trade_type = 'SALE'   THEN item_count ELSE 0 END) AS sale_count,
                       sum(CASE WHEN trade_type = 'JEONSE' THEN item_count ELSE 0 END) AS jeonse_count
                FROM (
                    SELECT %s AS band, trade_type,
                           percentile_cont(0.5) WITHIN GROUP (ORDER BY price_manwon)::bigint AS median,
                           count(*) AS item_count
                    FROM real_estate_transactions
                    WHERE cancelled = false AND gu_name = :gu AND %s = :norm
                      AND trade_type IN ('SALE','JEONSE')
                      AND price_manwon IS NOT NULL AND area_m2 IS NOT NULL
                      AND contract_date >= :since
                    GROUP BY band, trade_type
                ) grouped
                GROUP BY band
                ORDER BY min(CASE band
                    WHEN '~60㎡' THEN 1 WHEN '60~85㎡' THEN 2
                    WHEN '85~135㎡' THEN 3 ELSE 4 END)
                """).formatted(AREA_BAND, NORMALIZED_NAME))
                .param("gu", guName)
                .param("norm", complexNorm)
                .param("since", today.minusMonths(summaryMonths).withDayOfMonth(1))
                .query((rs, rowNum) -> {
                    Long sale = (Long) rs.getObject("sale_median");
                    Long jeonse = (Long) rs.getObject("jeonse_median");
                    Double ratio = sale != null && jeonse != null && sale > 0
                            ? Math.round((double) jeonse / sale * 1000) / 1000.0
                            : null;
                    Long gap = sale != null && jeonse != null ? sale - jeonse : null;
                    return new BandSummary(
                            rs.getString("band"),
                            sale,
                            jeonse,
                            ratio,
                            gap,
                            rs.getLong("sale_count"),
                            rs.getLong("jeonse_count"));
                })
                .list();
    }

    private static ComplexSearchItem mapSearchItem(
            java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new ComplexSearchItem(
                rs.getString("complex_norm"),
                rs.getString("display_name"),
                rs.getString("gu_name"),
                rs.getString("dong_name"),
                rs.getObject("build_year", Integer.class),
                rs.getLong("tx_count"),
                rs.getObject("last_contract_date", LocalDate.class),
                (Long) rs.getObject("latest_sale_price"),
                null);
    }

    private record Header(
            String displayName,
            String dongName,
            Integer buildYear,
            Integer householdCount,
            long count,
            long recentCount) {}

    private record SiteHeader(String name, String dongName) {}
}
