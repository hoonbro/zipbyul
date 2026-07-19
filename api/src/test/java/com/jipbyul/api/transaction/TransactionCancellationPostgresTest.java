package com.jipbyul.api.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import com.jipbyul.api.complex.ComplexService;
import com.jipbyul.api.complex.adapter.out.jdbc.JdbcComplexQueryStore;
import com.jipbyul.api.margin.SafetyMarginService;
import com.jipbyul.api.region.domain.RegionScope;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TransactionCancellationPostgresTest extends PostgresIntegrationTestSupport {

    private TransactionService transactionService;

    @BeforeEach
    void setUp() {
        jdbcClient.sql("DELETE FROM real_estate_transactions WHERE dedup_hash LIKE 'v31-test-%'").update();
        jdbcClient.sql("""
                DELETE FROM housing_complex
                WHERE gu_name='강남구' AND complex_norm IN ('서광아파트', '필터테스트')
                """).update();
        jdbcClient.sql("""
                DELETE FROM announcement_unit
                WHERE announcement_id IN (
                    SELECT id FROM housing_announcements WHERE dedup_hash = 'v31-test-announcement'
                )
                """).update();
        jdbcClient.sql("DELETE FROM housing_announcements WHERE dedup_hash = 'v31-test-announcement'").update();
        transactionService = new TransactionService(jdbcClient);
    }

    @Test
    void cancelledTransactionsAreExcludedFromListPreviousPriceAndComplexTrend() {
        LocalDate today = LocalDate.now();
        insertTransaction("old-active", 100_000, today.minusDays(10), false);
        insertTransaction("cancelled", 900_000, today.minusDays(5), true);
        insertTransaction("new-active", 120_000, today, false);

        var recent = transactionService.recent(TransactionFilter.empty(), 10);

        assertThat(recent.totalCount()).isEqualTo(2);
        assertThat(recent.items()).extracting(item -> item.priceManwon()).containsExactlyInAnyOrder(100_000L, 120_000L);
        assertThat(recent.items())
                .filteredOn(item -> item.priceManwon().equals(120_000L))
                .singleElement()
                .extracting(item -> item.prevPriceManwon())
                .isEqualTo(100_000L);

        var detail = new ComplexService(new JdbcComplexQueryStore(jdbcClient), transactionService)
                .detail("강남구", "서광아파트");
        assertThat(detail.recentTransactionCount()).isEqualTo(2);
        assertThat(detail.saleTrend()).singleElement().satisfies(point -> {
            assertThat(point.count()).isEqualTo(2);
            assertThat(point.medianManwon()).isEqualTo(110_000L);
        });
    }

    @Test
    void cancelledTransactionsAreExcludedFromSafetyMarginSamples() {
        LocalDate today = LocalDate.now();
        for (int i = 0; i < 5; i++) {
            insertTransaction("margin-active-" + i, 100_000, today.minusDays(i), false);
        }
        insertTransaction("margin-cancelled", 900_000, today, true);

        long announcementId = jdbcClient.sql("""
                INSERT INTO housing_announcements
                    (source_code, source_ref_id, title, supply_type, gu_name, apply_end,
                     complex_norm, dedup_hash)
                VALUES ('APPLYHOME_UNRANKED', 'v31-test-announcement', 'V31 안전마진',
                        'UNRANKED', '강남구', current_date + 10, '서광아파트',
                        'v31-test-announcement')
                RETURNING id
                """).query(Long.class).single();
        jdbcClient.sql("""
                INSERT INTO announcement_unit
                    (announcement_id, house_type, area_m2, supply_count,
                     supply_amount_manwon, dedup_hash)
                VALUES (:id, '59A', 59.67, 10, 50000, 'v31-test-unit')
                """).param("id", announcementId).update();

        var margin = new SafetyMarginService(jdbcClient)
                .compute(List.of(announcementId))
                .get(announcementId)
                .units()
                .getFirst();

        assertThat(margin.sampleCount()).isEqualTo(5);
        assertThat(margin.marketMedianManwon()).isEqualTo(100_000L);
    }

    @Test
    void recentFiltersPropertyTypeAndKaptHouseholdCount() {
        LocalDate today = LocalDate.now();
        insertTransaction("filter-apartment", 100_000, today, false);
        jdbcClient.sql("""
                INSERT INTO real_estate_transactions
                    (source_code, bjd_code, gu_name, dong_name, complex_name, trade_type,
                     price_manwon, contract_date, contract_month, dedup_hash)
                VALUES ('MOLIT_OFFI_TRADE', '1168000000', '강남구', '삼성동',
                        '서광아파트', 'SALE', 50000, :date, :month,
                        'v31-test-filter-officetel')
                """)
                .param("date", today)
                .param("month", today.toString().substring(0, 7))
                .update();
        jdbcClient.sql("""
                INSERT INTO housing_complex
                    (gu_name, complex_norm, display_name, transaction_count,
                     source_count, kapt_code, household_count)
                VALUES ('강남구', '서광아파트', '서광아파트', 2, 2,
                        'A-V31-TEST', 120)
                """).update();
        TransactionFilter filter = new TransactionFilter(
                null, null, null, null, RegionScope.ALL,
                null, List.of("APARTMENT"), 100L, 299L,
                null, null, null, null, null, null, null, null,
                null, null, null, null, null, null);

        var result = transactionService.recent(filter, 20);

        assertThat(result.totalCount()).isEqualTo(1);
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.complexName()).isEqualTo("서광아파트");
            assertThat(item.sourceName()).contains("아파트");
        });

        TransactionFilter conflictingFilter = new TransactionFilter(
                null, null, null, null, RegionScope.ALL,
                null, List.of("OFFICETEL"), 100L, 299L,
                null, null, null, null, null, null, null, null,
                null, null, null, null, null, null);
        assertThat(transactionService.recent(conflictingFilter, 20).totalCount()).isZero();
    }

    private void insertTransaction(String suffix, long price, LocalDate contractDate, boolean cancelled) {
        jdbcClient.sql("""
                INSERT INTO real_estate_transactions
                    (source_code, bjd_code, gu_name, dong_name, complex_name, trade_type,
                     area_m2, floor, price_manwon, contract_date, contract_month, build_year,
                     dedup_hash, cancelled, source_status)
                VALUES ('MOLIT_APT_TRADE', '1168000000', '강남구', '삼성동', '서광아파트',
                        'SALE', 59.67, 12, :price, :contractDate, :contractMonth,
                        :buildYear, :dedupHash, :cancelled,
                        CASE WHEN :cancelled THEN 'CANCELLED' ELSE 'ACTIVE' END)
                """)
                .param("price", price)
                .param("contractDate", contractDate)
                .param("contractMonth", contractDate.toString().substring(0, 7))
                .param("buildYear", LocalDate.now().getYear())
                .param("dedupHash", "v31-test-" + suffix)
                .param("cancelled", cancelled)
                .update();
    }
}
