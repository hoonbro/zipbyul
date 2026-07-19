package com.jipbyul.api.user.adapter.out.jdbc;

import com.jipbyul.api.user.application.api.PreferenceCommand;
import com.jipbyul.api.user.application.api.PreferenceView;
import com.jipbyul.api.user.application.api.PreferenceView.WatchRegionView;
import com.jipbyul.api.user.application.port.out.PreferenceStore;
import java.sql.Array;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPreferenceStore implements PreferenceStore {
    private final JdbcClient jdbcClient;

    public JdbcPreferenceStore(JdbcClient jdbcClient) { this.jdbcClient = jdbcClient; }

    @Override
    public PreferenceView load(UUID id) {
        List<WatchRegionView> regions = jdbcClient.sql("""
                SELECT w.gu_name, rc.sido_name FROM user_watch_regions w
                LEFT JOIN region_code rc ON rc.gu_name=w.gu_name AND rc.dong_name IS NULL
                WHERE w.anonymous_id=:id ORDER BY w.sort_order, w.id
                """).param("id", id)
                .query((rs, n) -> new WatchRegionView(rs.getString("gu_name"), rs.getString("sido_name")))
                .list();
        return jdbcClient.sql("""
                SELECT alert_level, interest_types, tx_alert_optin, daily_digest_enabled,
                       daily_digest_time, dnd_start, dnd_end, updated_at
                FROM user_preferences WHERE anonymous_id=:id
                """).param("id", id).query((rs, n) -> {
                    Array array = rs.getArray("interest_types");
                    List<String> types = array == null ? List.of() : Arrays.asList((String[]) array.getArray());
                    return new PreferenceView(id, rs.getString("alert_level"), types,
                            rs.getBoolean("tx_alert_optin"), rs.getBoolean("daily_digest_enabled"),
                            rs.getObject("daily_digest_time", LocalTime.class),
                            rs.getObject("dnd_start", LocalTime.class),
                            rs.getObject("dnd_end", LocalTime.class), regions,
                            rs.getObject("updated_at", OffsetDateTime.class));
                }).single();
    }

    @Override
    public boolean isDigestEnabled(UUID id) {
        return jdbcClient.sql("SELECT daily_digest_enabled FROM user_preferences WHERE anonymous_id=:id")
                .param("id", id).query(Boolean.class).optional().orElse(false);
    }

    @Override
    public Set<String> activeRegions() {
        return new LinkedHashSet<>(jdbcClient.sql(
                "SELECT DISTINCT gu_name FROM region_code WHERE is_active").query(String.class).list());
    }

    @Override
    public void save(UUID id, PreferenceCommand command) {
        String types = command.interestTypes().isEmpty() ? "{}" : "{" + command.interestTypes().stream()
                .map(Enum::name).collect(Collectors.joining(",")) + "}";
        jdbcClient.sql("""
                INSERT INTO user_preferences
                    (anonymous_id, alert_level, interest_types, tx_alert_optin,
                     daily_digest_enabled, daily_digest_time, dnd_start, dnd_end, updated_at)
                VALUES (:id, :level, :types::varchar[], :tx, :digest, :digestTime::time,
                        :dndStart::time, :dndEnd::time, now())
                ON CONFLICT (anonymous_id) DO UPDATE SET
                    alert_level=excluded.alert_level, interest_types=excluded.interest_types,
                    tx_alert_optin=excluded.tx_alert_optin,
                    daily_digest_enabled=excluded.daily_digest_enabled,
                    daily_digest_time=excluded.daily_digest_time, dnd_start=excluded.dnd_start,
                    dnd_end=excluded.dnd_end, updated_at=now()
                """).param("id", id).param("level", command.alertLevel().name())
                .param("types", types).param("tx", command.txAlertOptin())
                .param("digest", command.dailyDigestEnabled()).param("digestTime", command.dailyDigestTime())
                .param("dndStart", command.dndStart()).param("dndEnd", command.dndEnd()).update();
        jdbcClient.sql("DELETE FROM user_watch_regions WHERE anonymous_id=:id").param("id", id).update();
        int order = 0;
        for (String region : new LinkedHashSet<>(command.watchRegions())) {
            jdbcClient.sql("INSERT INTO user_watch_regions (anonymous_id, gu_name, sort_order) VALUES (:id,:gu,:ord)")
                    .param("id", id).param("gu", region).param("ord", order++).update();
        }
    }

    @Override
    public void resetDigestCursor(UUID id) {
        jdbcClient.sql("""
                INSERT INTO notification_digest_cursor (anonymous_id, last_fanout_seq)
                SELECT :id, last_value FROM notification_fanout_sequence WHERE singleton_id=1
                ON CONFLICT (anonymous_id) DO UPDATE
                SET last_fanout_seq=EXCLUDED.last_fanout_seq, updated_at=now()
                """).param("id", id).update();
    }
}
