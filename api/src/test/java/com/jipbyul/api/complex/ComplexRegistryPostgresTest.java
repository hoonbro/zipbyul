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
