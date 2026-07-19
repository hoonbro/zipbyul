package com.jipbyul.api.source.adapter.out.jdbc;

import com.jipbyul.api.source.application.api.SourceHealthView;
import com.jipbyul.api.source.application.api.SourceStatusView;
import com.jipbyul.api.source.application.port.out.SourceQueryStore;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcSourceQueryStore implements SourceQueryStore {
    private final JdbcClient jdbcClient;
    public JdbcSourceQueryStore(JdbcClient jdbcClient) { this.jdbcClient = jdbcClient; }

    @Override
    public List<SourceStatusView> statuses() {
        return jdbcClient.sql("""
                SELECT sr.source_code, sr.name, sr.grade, sh.last_success_at,
                       COALESCE(sh.display_available,true) AS display_available
                FROM source_registry sr LEFT JOIN source_health_status sh ON sh.source_code=sr.source_code
                ORDER BY sr.grade, sr.source_code
                """).query((rs, n) -> new SourceStatusView(rs.getString("source_code"), rs.getString("name"),
                        rs.getString("grade"), rs.getObject("last_success_at", OffsetDateTime.class),
                        rs.getBoolean("display_available"))).list();
    }

    @Override
    public List<SourceHealthView> health() {
        return jdbcClient.sql("""
                SELECT sr.source_code, sr.name, sr.grade, sr.collect_type,
                       sh.last_success_at, sh.last_failure_at, sh.last_failure_reason,
                       sh.last_status, sh.last_partial_at, sh.last_failure_scope::text,
                       COALESCE(sh.recent_collect_count,0) recent_collect_count,
                       COALESCE(sh.consecutive_failure_count,0) consecutive_failure_count,
                       COALESCE((SELECT sum(l.fetched_count) FROM collect_job_log l
                         WHERE l.source_code=sr.source_code AND l.status IN ('SUCCESS','PARTIAL')
                           AND l.started_at>=now()-interval '24 hours'),0) count_24h,
                       COALESCE(stats.success_runs,0) success_runs_24h,
                       COALESCE(stats.partial_runs,0) partial_runs_24h,
                       COALESCE(stats.failed_runs,0) failed_runs_24h,
                       COALESCE(sh.display_available,true) display_available
                FROM source_registry sr LEFT JOIN source_health_status sh ON sh.source_code=sr.source_code
                LEFT JOIN LATERAL (SELECT count(*) FILTER (WHERE status='SUCCESS') success_runs,
                    count(*) FILTER (WHERE status='PARTIAL') partial_runs,
                    count(*) FILTER (WHERE status='FAILED') failed_runs FROM collect_job_log
                    WHERE source_code=sr.source_code AND started_at>=now()-interval '24 hours') stats ON true
                ORDER BY sr.grade, sr.source_code
                """).query((rs, n) -> new SourceHealthView(
                        rs.getString("source_code"), rs.getString("name"), rs.getString("grade"),
                        rs.getString("collect_type"), rs.getObject("last_success_at", OffsetDateTime.class),
                        rs.getObject("last_failure_at", OffsetDateTime.class), rs.getString("last_failure_reason"),
                        rs.getString("last_status"), rs.getObject("last_partial_at", OffsetDateTime.class),
                        rs.getString("last_failure_scope"), rs.getInt("recent_collect_count"),
                        rs.getInt("consecutive_failure_count"), rs.getLong("count_24h"),
                        rs.getLong("success_runs_24h"), rs.getLong("partial_runs_24h"),
                        rs.getLong("failed_runs_24h"), rs.getBoolean("display_available"))).list();
    }
}
