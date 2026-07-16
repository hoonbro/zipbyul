package com.jipbyul.api.source;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.source.dto.SourceHealthItem;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/source-health")
public class SourceHealthController {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public SourceHealthController(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public List<SourceHealthItem> list() {
        return jdbcClient.sql("""
                SELECT sr.source_code, sr.name, sr.grade, sr.collect_type,
                       sh.last_success_at, sh.last_failure_at, sh.last_failure_reason,
                       sh.last_status, sh.last_partial_at, sh.last_failure_scope,
                       COALESCE(sh.recent_collect_count, 0) AS recent_collect_count,
                       COALESCE(sh.consecutive_failure_count, 0) AS consecutive_failure_count,
                       COALESCE(sh.display_available, true) AS display_available,
                       COALESCE((
                           SELECT sum(l.fetched_count) FROM collect_job_log l
                           WHERE l.source_code = sr.source_code
                             AND l.status IN ('SUCCESS', 'PARTIAL')
                             AND l.started_at >= now() - interval '24 hours'
                       ), 0) AS count_24h,
                       COALESCE(stats.success_runs, 0) AS success_runs_24h,
                       COALESCE(stats.partial_runs, 0) AS partial_runs_24h,
                       COALESCE(stats.failed_runs, 0) AS failed_runs_24h
                FROM source_registry sr
                LEFT JOIN source_health_status sh ON sh.source_code = sr.source_code
                LEFT JOIN LATERAL (
                    SELECT count(*) FILTER (WHERE status='SUCCESS') AS success_runs,
                           count(*) FILTER (WHERE status='PARTIAL') AS partial_runs,
                           count(*) FILTER (WHERE status='FAILED') AS failed_runs
                    FROM collect_job_log
                    WHERE source_code=sr.source_code
                      AND started_at >= now() - interval '24 hours'
                ) stats ON true
                ORDER BY sr.grade, sr.source_code
                """)
                .query((rs, n) -> new SourceHealthItem(
                        rs.getString("source_code"),
                        rs.getString("name"),
                        rs.getString("grade"),
                        rs.getString("collect_type"),
                        rs.getObject("last_success_at", OffsetDateTime.class),
                        rs.getObject("last_failure_at", OffsetDateTime.class),
                        rs.getString("last_failure_reason"),
                        rs.getString("last_status"),
                        rs.getObject("last_partial_at", OffsetDateTime.class),
                        json(rs, "last_failure_scope"),
                        rs.getInt("recent_collect_count"),
                        rs.getInt("consecutive_failure_count"),
                        rs.getLong("count_24h"),
                        rs.getLong("success_runs_24h"),
                        rs.getLong("partial_runs_24h"),
                        rs.getLong("failed_runs_24h"),
                        rs.getBoolean("display_available")))
                .list();
    }

    private JsonNode json(ResultSet rs, String column) throws SQLException {
        String value = rs.getString(column);
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.readTree(value);
        } catch (JsonProcessingException e) {
            throw new SQLException("invalid JSON in " + column, e);
        }
    }
}
