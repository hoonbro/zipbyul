package com.jipbyul.api.admin.adapter.out.jdbc;

import com.jipbyul.api.admin.application.api.PolicyEventCommand;
import com.jipbyul.api.admin.application.api.PolicyEventView;
import com.jipbyul.api.admin.application.port.out.PolicyEventStore;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcPolicyEventStore implements PolicyEventStore {

    private final JdbcClient jdbcClient;

    public JdbcPolicyEventStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    @Transactional
    public PolicyEventView save(PolicyEventCommand command) {
        PolicyEventView saved = jdbcClient.sql("""
                INSERT INTO policy_events
                    (source_code, event_type, title, event_date, is_seoul_wide,
                     source_url, dedup_hash)
                VALUES
                    ('ADMIN_MANUAL', 'POLICY_ANNOUNCEMENT', :title, :date, :wide, :url,
                     md5('POLICY_ANNOUNCEMENT_' || :title || '_' || :date)
                     || md5('POLICY_ANNOUNCEMENT_' || :title || '_' || :date))
                ON CONFLICT (dedup_hash) DO UPDATE
                    SET title=excluded.title,
                        event_date=excluded.event_date,
                        is_seoul_wide=excluded.is_seoul_wide,
                        source_url=excluded.source_url
                    WHERE policy_events.source_code='ADMIN_MANUAL'
                      AND policy_events.event_type='POLICY_ANNOUNCEMENT'
                RETURNING id, event_type, title, event_date, is_seoul_wide, source_url
                """)
                .param("title", command.title())
                .param("date", command.eventDate())
                .param("wide", command.seoulWide())
                .param("url", command.sourceUrl())
                .query(JdbcPolicyEventStore::map)
                .single();
        jdbcClient.sql("""
                DELETE FROM calendar_items
                WHERE ref_type='POLICY' AND ref_id=:id
                """)
                .param("id", saved.id())
                .update();
        jdbcClient.sql("""
                INSERT INTO calendar_items
                    (ref_type, ref_id, event_type, gu_name, event_date)
                VALUES ('POLICY', :id, 'POLICY_ANNOUNCEMENT', NULL, :date)
                """)
                .param("id", saved.id())
                .param("date", saved.eventDate())
                .update();
        return saved;
    }

    @Override
    public List<PolicyEventView> list(int limit) {
        return jdbcClient.sql("""
                SELECT id, event_type, title, event_date, is_seoul_wide, source_url
                FROM policy_events
                WHERE source_code='ADMIN_MANUAL'
                ORDER BY event_date DESC
                LIMIT :limit
                """)
                .param("limit", limit)
                .query(JdbcPolicyEventStore::map)
                .list();
    }

    private static PolicyEventView map(java.sql.ResultSet rs, int rowNum)
            throws java.sql.SQLException {
        return new PolicyEventView(
                rs.getLong("id"),
                rs.getString("event_type"),
                rs.getString("title"),
                rs.getObject("event_date", LocalDate.class),
                rs.getBoolean("is_seoul_wide"),
                rs.getString("source_url"));
    }
}
