package com.jipbyul.api.user;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.user.dto.PreferencesRequest;
import com.jipbyul.api.user.dto.PreferencesResponse;
import com.jipbyul.api.user.dto.WatchRegionDto;
import java.sql.Array;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PreferencesService {

    private static final LocalTime DEFAULT_DIGEST_TIME = LocalTime.of(8, 0);
    private static final LocalTime DEFAULT_DND_START = LocalTime.of(22, 0);
    private static final LocalTime DEFAULT_DND_END = LocalTime.of(8, 0);

    private final JdbcClient jdbcClient;
    private final AnonymousUserService anonymousUserService;

    public PreferencesService(JdbcClient jdbcClient, AnonymousUserService anonymousUserService) {
        this.jdbcClient = jdbcClient;
        this.anonymousUserService = anonymousUserService;
    }

    @Transactional
    public PreferencesResponse get(UUID anonymousId) {
        anonymousUserService.requireActive(anonymousId);
        return load(anonymousId);
    }

    @Transactional
    public PreferencesResponse update(UUID anonymousId, PreferencesRequest req) {
        anonymousUserService.requireActive(anonymousId);
        boolean wasDigestEnabled = jdbcClient.sql("""
                SELECT daily_digest_enabled FROM user_preferences WHERE anonymous_id=:id
                """).param("id", anonymousId).query(Boolean.class).optional().orElse(false);
        boolean digestEnabled = req.dailyDigestEnabled() == null || req.dailyDigestEnabled();

        List<WatchRegionDto> regions = req.watchRegions() == null ? List.of() : req.watchRegions();
        validateRegions(regions);

        String typesLiteral = toArrayLiteral(req.interestTypes());

        jdbcClient.sql("""
                INSERT INTO user_preferences
                    (anonymous_id, alert_level, interest_types, tx_alert_optin,
                     daily_digest_enabled, daily_digest_time, dnd_start, dnd_end, updated_at)
                VALUES
                    (:id, :alertLevel, :types::varchar[], :txOptin,
                     :digestEnabled, :digestTime::time, :dndStart::time, :dndEnd::time, now())
                ON CONFLICT (anonymous_id) DO UPDATE SET
                    alert_level = excluded.alert_level,
                    interest_types = excluded.interest_types,
                    tx_alert_optin = excluded.tx_alert_optin,
                    daily_digest_enabled = excluded.daily_digest_enabled,
                    daily_digest_time = excluded.daily_digest_time,
                    dnd_start = excluded.dnd_start,
                    dnd_end = excluded.dnd_end,
                    updated_at = now()
                """)
                .param("id", anonymousId)
                .param("alertLevel", req.alertLevel().name())
                .param("types", typesLiteral)
                .param("txOptin", req.txAlertOptin() != null && req.txAlertOptin())
                .param("digestEnabled", digestEnabled)
                .param("digestTime", req.dailyDigestTime() == null ? DEFAULT_DIGEST_TIME : req.dailyDigestTime())
                .param("dndStart", req.dndStart() == null ? DEFAULT_DND_START : req.dndStart())
                .param("dndEnd", req.dndEnd() == null ? DEFAULT_DND_END : req.dndEnd())
                .update();

        if (digestEnabled && !wasDigestEnabled) {
            jdbcClient.sql("""
                    INSERT INTO notification_digest_cursor (anonymous_id, last_fanout_seq)
                    SELECT :id, last_value FROM notification_fanout_sequence WHERE singleton_id=1
                    ON CONFLICT (anonymous_id) DO UPDATE
                    SET last_fanout_seq=EXCLUDED.last_fanout_seq, updated_at=now()
                    """).param("id", anonymousId).update();
        }

        replaceWatchRegions(anonymousId, regions);
        return load(anonymousId);
    }

    private PreferencesResponse load(UUID anonymousId) {
        List<WatchRegionDto> regions = jdbcClient.sql("""
                        SELECT w.gu_name, rc.sido_name
                        FROM user_watch_regions w
                        LEFT JOIN region_code rc ON rc.gu_name = w.gu_name AND rc.dong_name IS NULL
                        WHERE w.anonymous_id = :id ORDER BY w.sort_order, w.id
                        """)
                .param("id", anonymousId)
                .query((rs, n) -> new WatchRegionDto(
                        rs.getString("gu_name"), rs.getString("sido_name")))
                .list();

        return jdbcClient.sql("""
                SELECT alert_level, interest_types, tx_alert_optin, daily_digest_enabled,
                       daily_digest_time, dnd_start, dnd_end, updated_at
                FROM user_preferences WHERE anonymous_id = :id
                """)
                .param("id", anonymousId)
                .query((rs, n) -> {
                    Array arr = rs.getArray("interest_types");
                    List<String> types = arr == null
                            ? List.of()
                            : Arrays.asList((String[]) arr.getArray());
                    return new PreferencesResponse(
                            anonymousId,
                            rs.getString("alert_level"),
                            types,
                            rs.getBoolean("tx_alert_optin"),
                            rs.getBoolean("daily_digest_enabled"),
                            rs.getObject("daily_digest_time", LocalTime.class),
                            rs.getObject("dnd_start", LocalTime.class),
                            rs.getObject("dnd_end", LocalTime.class),
                            regions,
                            rs.getObject("updated_at", java.time.OffsetDateTime.class));
                })
                .single();
    }

    private void replaceWatchRegions(UUID anonymousId, List<WatchRegionDto> regions) {
        jdbcClient.sql("DELETE FROM user_watch_regions WHERE anonymous_id = :id")
                .param("id", anonymousId)
                .update();
        Set<String> unique = regions.stream()
                .map(WatchRegionDto::guName)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        int order = 0;
        for (String guName : unique) {
            jdbcClient.sql(
                    "INSERT INTO user_watch_regions (anonymous_id, gu_name, sort_order)"
                            + " VALUES (:id, :gu, :order)")
                    .param("id", anonymousId)
                    .param("gu", guName)
                    .param("order", order++)
                    .update();
        }
    }

    private void validateRegions(List<WatchRegionDto> regions) {
        if (regions.isEmpty()) {
            return;
        }
        Set<String> validGu = new LinkedHashSet<>(jdbcClient.sql(
                        "SELECT DISTINCT gu_name FROM region_code WHERE is_active")
                .query(String.class)
                .list());
        for (WatchRegionDto region : regions) {
            if (!validGu.contains(region.guName())) {
                throw new ApiException(ErrorCode.INVALID_REGION,
                        "지원하지 않는 자치구입니다: " + region.guName());
            }
        }
    }

    private String toArrayLiteral(List<InterestType> types) {
        if (types == null || types.isEmpty()) {
            return "{}";
        }
        return "{" + types.stream().map(Enum::name).collect(Collectors.joining(",")) + "}";
    }

}
