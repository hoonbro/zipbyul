package com.jipbyul.api.complex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.complex.adapter.out.jdbc.JdbcComplexQueryStore;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import com.jipbyul.api.transaction.TransactionService;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ComplexRegistryPostgresTest extends PostgresIntegrationTestSupport {

    private ComplexService service;

    @BeforeEach
    void setUp() {
        jdbcClient.sql("DELETE FROM housing_complex WHERE gu_name IN ('검색구', '다른구')").update();
        service = new ComplexService(
                new JdbcComplexQueryStore(jdbcClient), new TransactionService(jdbcClient));
    }

    @Test
    void searchReadsRegistryAndCapsResultsAtTwenty() {
        for (int i = 0; i < 25; i++) {
            jdbcClient.sql("""
                    INSERT INTO housing_complex
                        (gu_name, complex_norm, display_name, transaction_count,
                         source_count, build_year, last_contract_date, latest_sale_price_manwon)
                    VALUES ('검색구', :norm, :name, :count, 1, 2020, :date, :price)
                    """)
                    .param("norm", "검색단지" + (char) ('가' + i))
                    .param("name", "검색 단지 " + (char) ('가' + i))
                    .param("count", i + 1)
                    .param("date", LocalDate.of(2026, 7, 1).plusDays(i))
                    .param("price", 100_000L + i)
                    .update();
        }

        var result = service.search("검색구", "검색");

        assertThat(result.items()).hasSize(20);
        assertThat(result.items()).allMatch(item -> item.guName().equals("검색구"));
        assertThat(result.items()).allMatch(item -> item.buildYear().equals(2020));
    }

    @Test
    void searchDoesNotFallBackToTransactionFullScan() {
        jdbcClient.sql("""
                INSERT INTO real_estate_transactions
                    (source_code, bjd_code, gu_name, complex_name, trade_type,
                     price_manwon, contract_date, contract_month, dedup_hash)
                VALUES ('MOLIT_APT_TRADE', '1168000000', '검색구', '고립 실거래 단지',
                        'SALE', 100000, current_date, to_char(current_date, 'YYYY-MM'),
                        'v34-isolated-transaction')
                ON CONFLICT (dedup_hash) DO NOTHING
                """).update();

        assertThat(service.search("검색구", "고립").items()).isEmpty();
    }

    @Test
    void detailUsesLatestTransactionBuildYearInsteadOfMaximumYear() {
        jdbcClient.sql("""
                DELETE FROM real_estate_transactions
                WHERE gu_name = '검색구' AND complex_name LIKE '준공연도 검증%'
                """).update();
        jdbcClient.sql("""
                INSERT INTO real_estate_transactions
                    (source_code, bjd_code, gu_name, dong_name, complex_name, trade_type,
                     price_manwon, build_year, contract_date, contract_month, dedup_hash)
                VALUES
                    ('MOLIT_APT_TRADE', '1168000000', '검색구', '이전동', '준공연도 검증 1차',
                     'SALE', 100000, 2001, '2026-06-01', '2026-06', 'complex-build-year-old'),
                    ('MOLIT_APT_TRADE', '1168000000', '검색구', '최근동', '준공연도 검증 2차',
                     'SALE', 110000, 1988, '2026-07-20', '2026-07', 'complex-build-year-latest')
                """).update();

        var detail = new JdbcComplexQueryStore(jdbcClient)
                .detail("검색구", "준공연도검증", LocalDate.of(2026, 7, 23), 12, 6)
                .orElseThrow();

        assertThat(detail.buildYear()).isEqualTo(1988);
        assertThat(detail.dongName()).isEqualTo("최근동");
    }

    @Test
    void detailExposesHouseholdCountFromRegistry() {
        jdbcClient.sql("""
                INSERT INTO real_estate_transactions
                    (source_code, bjd_code, gu_name, dong_name, complex_name, trade_type,
                     price_manwon, contract_date, contract_month, dedup_hash)
                VALUES ('MOLIT_APT_TRADE', '1168000000', '세대구', '세대동', '세대수 검증 단지',
                        'SALE', 100000, '2026-07-01', '2026-07', 'complex-household-tx')
                ON CONFLICT (dedup_hash) DO NOTHING
                """).update();
        jdbcClient.sql("""
                INSERT INTO housing_complex
                    (gu_name, complex_norm, display_name, transaction_count, source_count,
                     household_count)
                VALUES ('세대구', '세대수검증단지', '세대수 검증 단지', 1, 1, 3885)
                ON CONFLICT (gu_name, complex_norm)
                DO UPDATE SET household_count = excluded.household_count
                """).update();

        var detail = new JdbcComplexQueryStore(jdbcClient)
                .detail("세대구", "세대수검증단지", LocalDate.of(2026, 7, 23), 12, 6)
                .orElseThrow();

        assertThat(detail.householdCount()).isEqualTo(3885);
    }

    @Test
    void detailListsInProgressAnnouncementsMatchedViaSite() {
        jdbcClient.sql("""
                INSERT INTO real_estate_transactions
                    (source_code, bjd_code, gu_name, dong_name, complex_name, trade_type,
                     price_manwon, contract_date, contract_month, dedup_hash)
                VALUES ('MOLIT_APT_TRADE', '1168000000', '공고구', '공고동', '사이트 매칭 단지',
                        'SALE', 100000, '2026-07-10', '2026-07', 'site-match-complex-tx')
                ON CONFLICT (dedup_hash) DO NOTHING
                """).update();
        // 이 단지를 하나의 site로 갖는, 마감이 아직 안 지난 공고 + 이미 마감된 공고
        long openId = insertAnnouncement("SITE-OPEN", "사이트 매칭 공고", LocalDate.of(2026, 8, 20));
        long closedId = insertAnnouncement("SITE-CLOSED", "지난 공고", LocalDate.of(2026, 1, 5));
        insertSite(openId, "사이트 매칭 단지", "사이트매칭단지");
        insertSite(closedId, "사이트 매칭 단지", "사이트매칭단지");

        var detail = new JdbcComplexQueryStore(jdbcClient)
                .detail("공고구", "사이트매칭단지", LocalDate.of(2026, 7, 23), 12, 6)
                .orElseThrow();

        assertThat(detail.announcements()).extracting(a -> a.id()).containsExactly(openId);
    }

    @Test
    void detailFallsBackToSiteWhenComplexHasNoTransactions() {
        // 실거래가 전혀 없는 단지지만 진행중 공고가 사이트로 매칭됨(신축 행복주택 시나리오)
        long annId = insertAnnouncement("SITE-NOTX", "무실거래 신축 공고", LocalDate.of(2026, 8, 30));
        jdbcClient.sql("""
                INSERT INTO announcement_site
                    (announcement_id, site_kind, name, gu_name, dong_name, complex_norm, dedup_hash)
                VALUES (:aid, 'COMPLEX', '신축 행복주택 단지', '공고구', '신축동', '신축행복주택단지', :hash)
                ON CONFLICT (dedup_hash) DO NOTHING
                """)
                .param("aid", annId)
                .param("hash", "site-notx-" + annId)
                .update();

        var detail = new JdbcComplexQueryStore(jdbcClient)
                .detail("공고구", "신축행복주택단지", LocalDate.of(2026, 7, 23), 12, 6)
                .orElseThrow();

        assertThat(detail.displayName()).isEqualTo("신축 행복주택 단지");
        assertThat(detail.dongName()).isEqualTo("신축동");
        assertThat(detail.recentTransactionCount()).isZero();
        assertThat(detail.bandSummary()).isEmpty();
        assertThat(detail.announcements()).extracting(a -> a.id()).containsExactly(annId);
    }

    private long insertAnnouncement(String ref, String title, LocalDate applyEnd) {
        return jdbcClient.sql("""
                INSERT INTO housing_announcements
                    (source_code, source_ref_id, pblanc_no, title, supply_type, gu_name,
                     apply_start, apply_end, is_displayable, summary_json, dedup_hash,
                     presentation_type)
                VALUES ('LH_NOTICE', :ref, :ref, :title, 'HAPPY_HOUSE', '공고구',
                        :start, :end, true, '{}', :ref, 'COMPLEX_RENTAL')
                ON CONFLICT (dedup_hash) DO UPDATE SET apply_end = excluded.apply_end
                RETURNING id
                """)
                .param("ref", ref)
                .param("title", title)
                .param("start", applyEnd.minusDays(7))
                .param("end", applyEnd)
                .query(Long.class)
                .single();
    }

    private void insertSite(long announcementId, String name, String complexNorm) {
        jdbcClient.sql("""
                INSERT INTO announcement_site
                    (announcement_id, site_kind, name, gu_name, complex_norm, dedup_hash)
                VALUES (:aid, 'COMPLEX', :name, '공고구', :norm, :hash)
                ON CONFLICT (dedup_hash) DO NOTHING
                """)
                .param("aid", announcementId)
                .param("name", name)
                .param("norm", complexNorm)
                .param("hash", "site-" + announcementId)
                .update();
    }

    @Test
    void normalizedEmptyTermDoesNotMatchEveryRegistryRow() {
        jdbcClient.sql("""
                INSERT INTO housing_complex
                    (gu_name, complex_norm, display_name, transaction_count, source_count)
                VALUES ('검색구', '숫자없는단지', '숫자 없는 단지', 1, 1)
                """).update();

        assertThat(service.search("검색구", "12").items()).isEmpty();
    }

    @Test
    void controllerAllowsAllRegionsAndRequiresTwoCharacterQuery() {
        ComplexController controller = new ComplexController(service);

        assertThat(controller.search(null, "검색")).isNotNull();
        assertThatThrownBy(() -> controller.search("검색구", "검"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("두 글자");
    }

    @Test
    void searchWithoutGuFindsComplexesAcrossRegions() {
        jdbcClient.sql("""
                INSERT INTO housing_complex
                    (gu_name, complex_norm, display_name, transaction_count, source_count)
                VALUES
                    ('검색구', '전체검색단지하나', '전체 검색 단지 하나', 2, 1),
                    ('다른구', '전체검색단지둘', '전체 검색 단지 둘', 1, 1)
                """).update();

        assertThat(service.search(null, "전체 검색").items())
                .extracting(item -> item.guName())
                .containsExactlyInAnyOrder("검색구", "다른구");
        assertThat(service.search("검색구", "전체 검색").items())
                .allMatch(item -> item.guName().equals("검색구"));
    }

    @Test
    void trigramIndexSupportsRegistryNameLookup() throws Exception {
        List<String> plan = new ArrayList<>();
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute("SET enable_seqscan=off");
            try (ResultSet rows = statement.executeQuery("""
                    EXPLAIN SELECT id FROM housing_complex
                    WHERE display_name ILIKE '%검색%'
                    """)) {
                while (rows.next()) {
                    plan.add(rows.getString(1));
                }
            }
        }

        assertThat(String.join("\n", plan)).contains("idx_housing_complex_display_trgm");
    }
}
