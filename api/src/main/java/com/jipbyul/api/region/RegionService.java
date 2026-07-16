package com.jipbyul.api.region;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.common.Times;
import com.jipbyul.api.region.dto.RegionGroupsResponse;
import com.jipbyul.api.region.dto.RegionItem;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class RegionService {

    private static final int RECENT_TX_DAYS = 30;

    private final JdbcClient jdbcClient;

    public RegionService(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** 시/도 그룹 지역 목록 + 지역별 진행중 공고/최근 30일 실거래 건수 (RG1/RG2). */
    public RegionGroupsResponse groups() {
        var today = Times.today();
        var since = today.minusDays(RECENT_TX_DAYS).atStartOfDay(Times.KST).toOffsetDateTime();
        record Row(String sidoCode, String sidoName, RegionGroupsResponse.Region region) {}
        List<Row> rows = jdbcClient.sql("""
                SELECT rc.bjd_code, rc.gu_name, rc.sido_code, rc.sido_name,
                       (SELECT count(*) FROM housing_announcements ha
                         WHERE ha.is_displayable
                           AND (ha.gu_name = rc.gu_name OR EXISTS (
                             SELECT 1 FROM announcement_region ar
                             WHERE ar.announcement_id=ha.id AND ar.gu_name=rc.gu_name))
                           AND ha.apply_end >= :today) AS announcement_count,
                       (SELECT count(*) FROM real_estate_transactions t
                         WHERE t.cancelled = false AND t.gu_name = rc.gu_name
                           AND t.first_seen_at >= :since) AS transaction_count
                FROM region_code rc
                WHERE rc.dong_name IS NULL AND rc.is_active
                ORDER BY rc.sido_code, rc.gu_name
                """)
                .param("today", today)
                .param("since", since)
                .query((rs, n) -> new Row(
                        rs.getString("sido_code"),
                        rs.getString("sido_name"),
                        new RegionGroupsResponse.Region(
                                rs.getString("bjd_code"),
                                rs.getString("gu_name"),
                                rs.getLong("announcement_count"),
                                rs.getLong("transaction_count"))))
                .list();

        Map<String, RegionGroupsResponse.Sido> sidos = new LinkedHashMap<>();
        for (Row row : rows) {
            sidos.computeIfAbsent(row.sidoCode(),
                    code -> new RegionGroupsResponse.Sido(code, row.sidoName(), new ArrayList<>()))
                    .regions().add(row.region());
        }
        return new RegionGroupsResponse(List.copyOf(sidos.values()));
    }

    /** 자치구 하위 법정동(동) 목록. 구 레벨 행(dong_name NULL)은 제외. */
    public List<RegionItem> dongs(String guName) {
        if (guName == null || guName.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_REGION, "자치구(gu)가 필요합니다.");
        }
        List<RegionItem> items = jdbcClient.sql("""
                SELECT bjd_code, gu_name, dong_name FROM region_code
                WHERE gu_name = :gu AND dong_name IS NOT NULL AND is_active
                ORDER BY dong_name
                """)
                .param("gu", guName)
                .query((rs, n) -> new RegionItem(
                        rs.getString("bjd_code"), rs.getString("gu_name"), rs.getString("dong_name")))
                .list();
        if (items.isEmpty()) {
            Boolean exists = jdbcClient.sql("""
                    SELECT EXISTS (
                        SELECT 1 FROM region_code
                        WHERE gu_name = :gu AND dong_name IS NULL AND is_active
                    )
                    """)
                    .param("gu", guName)
                    .query(Boolean.class)
                    .single();
            if (!Boolean.TRUE.equals(exists)) {
                throw new ApiException(ErrorCode.INVALID_REGION, "지원하지 않는 자치구입니다: " + guName);
            }
        }
        return items;
    }
}
