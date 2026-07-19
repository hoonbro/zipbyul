package com.jipbyul.api.feed.adapter.out.jdbc;

import com.jipbyul.api.feed.application.api.FeedEventCandidate;
import com.jipbyul.api.feed.application.api.FeedFreshness;
import com.jipbyul.api.feed.application.port.out.FeedQueryStore;
import java.sql.Array;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcFeedQueryStore implements FeedQueryStore {

    private final JdbcClient jdbcClient;

    public JdbcFeedQueryStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public List<String> interestTypes(UUID anonymousId) {
        return jdbcClient.sql("SELECT interest_types FROM user_preferences WHERE anonymous_id = :id")
                .param("id", anonymousId)
                .query((rs, rowNum) -> {
                    Array values = rs.getArray("interest_types");
                    return values == null
                            ? List.<String>of()
                            : Arrays.asList((String[]) values.getArray());
                })
                .optional()
                .orElse(List.of());
    }

    @Override
    public List<FeedEventCandidate> urgentCandidates(LocalDate from, LocalDate until) {
        return jdbcClient.sql("""
                SELECT ci.id, ci.ref_id, ci.event_type, ci.gu_name, ci.event_date,
                       ha.title, ha.supply_type, ha.price_cap_yn, ha.winner_announce_date,
                       sr.name AS source_name
                FROM calendar_items ci
                JOIN housing_announcements ha
                  ON ci.ref_type = 'ANNOUNCEMENT' AND ha.id = ci.ref_id
                JOIN source_registry sr ON sr.source_code = ha.source_code
                WHERE ci.event_type IN ('APPLICATION_DEADLINE', 'APPLICATION_START')
                  AND ha.is_displayable
                  AND ci.event_date BETWEEN :from AND :until
                """)
                .param("from", from)
                .param("until", until)
                .query((rs, rowNum) -> new FeedEventCandidate(
                        rs.getLong("id"),
                        rs.getLong("ref_id"),
                        rs.getString("event_type"),
                        rs.getString("gu_name"),
                        rs.getObject("event_date", LocalDate.class),
                        rs.getString("title"),
                        rs.getString("supply_type"),
                        (Boolean) rs.getObject("price_cap_yn"),
                        rs.getObject("winner_announce_date", LocalDate.class),
                        rs.getString("source_name")))
                .list();
    }

    @Override
    public Map<Long, Long> minimumDeposits(List<Long> announcementIds) {
        if (announcementIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> deposits = new HashMap<>();
        jdbcClient.sql("""
                SELECT announcement_id, min(supply_amount_manwon) AS deposit
                FROM announcement_unit
                WHERE announcement_id IN (:ids) AND supply_amount_manwon IS NOT NULL
                GROUP BY announcement_id
                """)
                .param("ids", announcementIds)
                .query((rs, rowNum) -> deposits.put(
                        rs.getLong("announcement_id"), rs.getLong("deposit")))
                .list();
        return deposits;
    }

    @Override
    public FeedFreshness freshness() {
        return jdbcClient.sql("""
                SELECT max(last_success_at) AS last_success,
                       bool_or(NOT COALESCE(display_available, true)) AS any_unavailable
                FROM source_health_status
                """)
                .query((rs, rowNum) -> new FeedFreshness(
                        rs.getObject("last_success", OffsetDateTime.class),
                        rs.getBoolean("any_unavailable")))
                .single();
    }
}
