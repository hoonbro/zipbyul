package com.jipbyul.api.marketindex;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.marketindex.application.api.MarketOutlookCard;
import com.jipbyul.api.marketindex.application.api.MarketOutlookQuery;
import com.jipbyul.api.marketindex.dto.HousePriceOutlookResponse;
import com.jipbyul.api.marketindex.dto.HousePriceOutlookResponse.Current;
import com.jipbyul.api.marketindex.dto.HousePriceOutlookResponse.Point;
import com.jipbyul.api.marketindex.dto.HousePriceOutlookResponse.Source;
import com.jipbyul.api.marketindex.dto.SelfIndexResponse;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class MarketIndexService implements MarketOutlookQuery {

    private static final String DEFAULT_HOUSE_PRICE_REGION = "SEOUL";
    private static final Map<String, String> HOUSE_PRICE_INDEX_CODES =
            Map.of("SEOUL", "HOUSE_PRICE_OUTLOOK_SEOUL_CSI",
                    "GYEONGGI", "HOUSE_PRICE_OUTLOOK_GYEONGGI_CSI");
    private static final String DISCLAIMER =
            "전망 심리는 실제 가격 변동과 다를 수 있으며 투자 판단의 근거가 아닙니다.";

    private static final Map<String, String> SELF_INDEX_NAMES =
            Map.of("MARKET_TEMP", "집별 시장온도", "JEONSE_TEMP", "전세 온도");
    private static final Map<String, String> REGION_NAMES =
            Map.of("SEOUL", "서울", "GYEONGGI", "경기");
    private static final String SELF_INDEX_DISCLAIMER =
            "실거래 데이터로 산출한 참고용 지표이며(50=평년) 투자 판단의 근거가 아닙니다.";

    private final JdbcClient jdbcClient;

    public MarketIndexService(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public HousePriceOutlookResponse housePriceOutlook() {
        return housePriceOutlook(DEFAULT_HOUSE_PRICE_REGION);
    }

    public HousePriceOutlookResponse housePriceOutlook(String region) {
        String normalizedRegion = region == null ? DEFAULT_HOUSE_PRICE_REGION : region.trim().toUpperCase();
        String indexCode = HOUSE_PRICE_INDEX_CODES.get(normalizedRegion);
        if (indexCode == null) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "region은 SEOUL/GYEONGGI 중 하나여야 합니다.");
        }

        IndexMeta meta = jdbcClient.sql("""
                SELECT mi.name, mi.region, sr.name AS provider
                FROM market_indices mi
                JOIN source_registry sr ON sr.source_code = mi.source_code
                WHERE mi.index_code = :code
                """)
                .param("code", indexCode)
                .query((rs, n) -> new IndexMeta(rs.getString("name"), rs.getString("region"), rs.getString("provider")))
                .optional()
                .orElseThrow(() -> new ApiException(ErrorCode.UPSTREAM_UNAVAILABLE,
                        "해당 지역 집값전망 데이터가 아직 없습니다."));

        List<Snapshot> snapshots = jdbcClient.sql("""
                SELECT base_month, value, band, collected_at
                FROM market_index_snapshots
                WHERE index_code = :code
                ORDER BY base_month
                """)
                .param("code", indexCode)
                .query((rs, n) -> new Snapshot(
                        rs.getString("base_month"),
                        rs.getBigDecimal("value"),
                        rs.getString("band"),
                        rs.getObject("collected_at", OffsetDateTime.class)))
                .list();

        if (snapshots.isEmpty()) {
            throw new ApiException(ErrorCode.UPSTREAM_UNAVAILABLE,
                    "해당 지역 집값전망 데이터가 아직 없습니다.");
        }

        Snapshot latest = snapshots.get(snapshots.size() - 1);
        BigDecimal change = snapshots.size() >= 2
                ? latest.value().subtract(snapshots.get(snapshots.size() - 2).value())
                : null;

        List<Point> history = snapshots.stream()
                .map(s -> new Point(s.baseMonth(), s.value()))
                .toList();

        OffsetDateTime lastCollectedAt = snapshots.stream()
                .map(Snapshot::collectedAt)
                .max(OffsetDateTime::compareTo)
                .orElse(latest.collectedAt());

        return new HousePriceOutlookResponse(
                indexCode,
                meta.name(),
                meta.region(),
                new Current(latest.baseMonth(), latest.value(), latest.band(), change),
                history,
                new Source(meta.name(), meta.provider(), lastCollectedAt),
                DISCLAIMER);
    }

    /** 홈 피드용 요약 카드 (출처 URL 포함). */
    @Override
    public MarketOutlookCard housePriceOutlookCard() {
        HousePriceOutlookResponse r = housePriceOutlook();
        String sourceUrl = jdbcClient.sql("""
                SELECT sr.base_url
                FROM market_indices mi
                JOIN source_registry sr ON sr.source_code = mi.source_code
                WHERE mi.index_code = :code
                """)
                .param("code", HOUSE_PRICE_INDEX_CODES.get(DEFAULT_HOUSE_PRICE_REGION))
                .query(String.class)
                .optional()
                .orElse(null);
        return new MarketOutlookCard(
                r.indexCode(), r.name(), r.region(),
                r.current().value(), r.current().band(), r.current().baseMonth(),
                r.source().name(), sourceUrl, r.source().lastCollectedAt(), r.disclaimer());
    }

    /** 자체 산출 지수(시장온도·전세온도) 서빙. range=12w(기본)|1y. */
    public SelfIndexResponse selfIndex(String indexCode, String region, String range) {
        String name = SELF_INDEX_NAMES.get(indexCode);
        if (name == null) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "알 수 없는 지수: " + indexCode);
        }
        String regionName = REGION_NAMES.get(region);
        if (regionName == null) {
            throw new ApiException(ErrorCode.INVALID_ENUM, "region은 SEOUL/GYEONGGI 중 하나여야 합니다.");
        }
        int limit = "1y".equals(range) ? 53 : 12;

        List<SelfPoint> desc = jdbcClient.sql("""
                SELECT period_start, value, band, computed_at
                FROM market_index_values
                WHERE index_code = :code AND region = :region
                ORDER BY period_start DESC
                LIMIT :limit
                """)
                .param("code", indexCode)
                .param("region", region)
                .param("limit", limit)
                .query((rs, n) -> new SelfPoint(
                        rs.getObject("period_start", java.time.LocalDate.class).toString(),
                        rs.getBigDecimal("value"),
                        rs.getString("band"),
                        rs.getObject("computed_at", OffsetDateTime.class)))
                .list();

        if (desc.isEmpty()) {
            throw new ApiException(ErrorCode.UPSTREAM_UNAVAILABLE, "아직 산출된 지수가 없습니다.");
        }

        // DESC 조회 → 시계열은 오름차순으로 뒤집는다.
        List<SelfPoint> asc = desc.reversed();
        SelfPoint latest = asc.get(asc.size() - 1);
        BigDecimal change = asc.size() >= 2
                ? latest.value().subtract(asc.get(asc.size() - 2).value())
                : null;

        List<SelfIndexResponse.Point> history = asc.stream()
                .map(p -> new SelfIndexResponse.Point(p.periodStart(), p.value()))
                .toList();

        return new SelfIndexResponse(
                indexCode, name, region, regionName,
                new SelfIndexResponse.Current(latest.periodStart(), latest.value(), latest.band(), change),
                history,
                latest.computedAt(),
                SELF_INDEX_DISCLAIMER);
    }

    private record IndexMeta(String name, String region, String provider) {}

    private record Snapshot(String baseMonth, BigDecimal value, String band, OffsetDateTime collectedAt) {}

    private record SelfPoint(String periodStart, BigDecimal value, String band, OffsetDateTime computedAt) {}
}
