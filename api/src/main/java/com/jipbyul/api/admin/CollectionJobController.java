package com.jipbyul.api.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.admin.dto.CollectJobLog;
import com.jipbyul.api.admin.dto.CollectionJob;
import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 내부용 — 운영자가 수집 배치를 수동 큐잉. collector 스케줄러가 PENDING 행을 폴링·실행한다. */
@RestController
@RequestMapping("/internal/admin/collect")
public class CollectionJobController {

    private static final Set<String> ALLOWED = Set.of("applyhome", "lh", "molit", "ecos");

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public CollectionJobController(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    @PostMapping
    public CollectionJob enqueue(@RequestBody CollectCommand command) {
        String source = command.source() == null ? "" : command.source().trim();
        if (!ALLOWED.contains(source)) {
            throw new ApiException(ErrorCode.INVALID_ENUM,
                    "source는 applyhome/lh/molit/ecos 중 하나여야 합니다.");
        }
        return jdbcClient.sql("""
                INSERT INTO collection_job (source, status)
                VALUES (:source, 'PENDING')
                RETURNING id, source, status, requested_at, started_at, finished_at, message, result_json
                """)
                .param("source", source)
                .query(this::map)
                .single();
    }

    @GetMapping("/jobs")
    public List<CollectionJob> jobs(@RequestParam(defaultValue = "20") int limit) {
        return jdbcClient.sql("""
                SELECT id, source, status, requested_at, started_at, finished_at, message, result_json
                FROM collection_job
                ORDER BY requested_at DESC
                LIMIT :limit
                """)
                .param("limit", Math.min(Math.max(limit, 1), 100))
                .query(this::map)
                .list();
    }

    /** B1 실행 로그 — CRON 스케줄 + MANUAL 수동 실행 전체(collect_job_log). */
    @GetMapping("/logs")
    public List<CollectJobLog> logs(@RequestParam(defaultValue = "30") int limit) {
        return jdbcClient.sql("""
                SELECT id, source_code, status, trigger, fetched_count, new_count,
                       duplicate_count, attempted_count, succeeded_count, failed_count,
                       excluded_count, failure_reasons, failure_reason, started_at, finished_at
                FROM collect_job_log
                ORDER BY started_at DESC
                LIMIT :limit
                """)
                .param("limit", Math.min(Math.max(limit, 1), 200))
                .query((rs, n) -> new CollectJobLog(
                        rs.getLong("id"),
                        rs.getString("source_code"),
                        rs.getString("status"),
                        rs.getString("trigger"),
                        (Integer) rs.getObject("fetched_count"),
                        (Integer) rs.getObject("new_count"),
                        (Integer) rs.getObject("duplicate_count"),
                        rs.getInt("attempted_count"),
                        rs.getInt("succeeded_count"),
                        rs.getInt("failed_count"),
                        rs.getInt("excluded_count"),
                        json(rs, "failure_reasons"),
                        rs.getString("failure_reason"),
                        rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("finished_at", OffsetDateTime.class)))
                .list();
    }

    private CollectionJob map(ResultSet rs, int rowNum) throws SQLException {
        return new CollectionJob(
                rs.getLong("id"),
                rs.getString("source"),
                rs.getString("status"),
                rs.getObject("requested_at", OffsetDateTime.class),
                rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class),
                rs.getString("message"),
                json(rs, "result_json"));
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

    public record CollectCommand(String source) {}
}
