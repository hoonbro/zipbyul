package com.jipbyul.api.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jipbyul.api.admin.adapter.out.jdbc.JdbcPolicyEventStore;
import com.jipbyul.api.admin.application.api.PolicyEventCommand;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.IncorrectResultSizeDataAccessException;

class PolicyEventOwnershipPostgresTest extends PostgresIntegrationTestSupport {

    private static final String TITLE_PREFIX = "writer-boundary-policy-";

    @BeforeEach
    void setUp() {
        cleanUp();
    }

    @AfterEach
    void tearDown() {
        cleanUp();
    }

    @Test
    void writesOnlyAdminManualPolicyAndItsCalendarRow() {
        JdbcPolicyEventStore store = new JdbcPolicyEventStore(jdbcClient);
        LocalDate date = LocalDate.of(2030, 1, 15);

        var saved = store.save(new PolicyEventCommand(
                TITLE_PREFIX + "manual", date, "https://example.com/policy", true));

        assertThat(jdbcClient.sql("SELECT source_code FROM policy_events WHERE id=:id")
                .param("id", saved.id())
                .query(String.class)
                .single()).isEqualTo("ADMIN_MANUAL");
        assertThat(jdbcClient.sql("""
                SELECT count(*) FROM calendar_items
                WHERE ref_type='POLICY' AND ref_id=:id
                  AND event_type='POLICY_ANNOUNCEMENT' AND event_date=:date
                """)
                .param("id", saved.id())
                .param("date", date)
                .query(Integer.class)
                .single()).isEqualTo(1);
    }

    @Test
    void doesNotOverwriteAnotherSourceOnDedupConflict() {
        JdbcPolicyEventStore store = new JdbcPolicyEventStore(jdbcClient);
        String title = TITLE_PREFIX + "foreign";
        LocalDate date = LocalDate.of(2030, 2, 20);
        long foreignId = jdbcClient.sql("""
                INSERT INTO policy_events
                    (source_code, event_type, title, event_date, is_seoul_wide, dedup_hash)
                VALUES
                    ('BOK_MPC', 'POLICY_ANNOUNCEMENT', :title, :date, false,
                     md5('POLICY_ANNOUNCEMENT_' || :title || '_' || :date)
                     || md5('POLICY_ANNOUNCEMENT_' || :title || '_' || :date))
                RETURNING id
                """)
                .param("title", title)
                .param("date", date)
                .query(Long.class)
                .single();

        assertThatThrownBy(() -> store.save(new PolicyEventCommand(
                title, date, "https://example.com/attempt", true)))
                .isInstanceOf(IncorrectResultSizeDataAccessException.class);

        assertThat(jdbcClient.sql("""
                SELECT source_code, is_seoul_wide, source_url
                FROM policy_events WHERE id=:id
                """)
                .param("id", foreignId)
                .query((rs, rowNum) -> new Object[] {
                    rs.getString("source_code"),
                    rs.getBoolean("is_seoul_wide"),
                    rs.getString("source_url")
                })
                .single())
                .containsExactly("BOK_MPC", false, null);
        assertThat(jdbcClient.sql("""
                SELECT count(*) FROM calendar_items
                WHERE ref_type='POLICY' AND ref_id=:id
                """)
                .param("id", foreignId)
                .query(Integer.class)
                .single()).isZero();
    }

    private static void cleanUp() {
        jdbcClient.sql("""
                DELETE FROM calendar_items
                WHERE ref_type='POLICY' AND ref_id IN (
                    SELECT id FROM policy_events WHERE title LIKE :prefix
                )
                """)
                .param("prefix", TITLE_PREFIX + "%")
                .update();
        jdbcClient.sql("DELETE FROM policy_events WHERE title LIKE :prefix")
                .param("prefix", TITLE_PREFIX + "%")
                .update();
    }
}
