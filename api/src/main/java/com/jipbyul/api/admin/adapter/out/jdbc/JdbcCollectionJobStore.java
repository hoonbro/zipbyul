package com.jipbyul.api.admin.adapter.out.jdbc;

import com.jipbyul.api.admin.application.api.CollectionJobView;
import com.jipbyul.api.admin.application.api.CollectionLogView;
import com.jipbyul.api.admin.application.port.out.CollectionJobStore;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcCollectionJobStore implements CollectionJobStore {

    private final JdbcClient jdbcClient;

    public JdbcCollectionJobStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public CollectionJobView enqueue(String source) {
        return jdbcClient.sql("""
                INSERT INTO collection_job (source, status)
                VALUES (:source, 'PENDING')
                RETURNING id, source, status, requested_at, started_at, finished_at, message, result_json
                """)
                .param("source", source)
                .query(JdbcCollectionJobStore::mapJob)
                .single();
    }

    @Override
    public List<CollectionJobView> jobs(int limit) {
        return jdbcClient.sql("""
                SELECT id, source, status, requested_at, started_at, finished_at, message, result_json
                FROM collection_job
                ORDER BY requested_at DESC
                LIMIT :limit
                """)
                .param("limit", limit)
                .query(JdbcCollectionJobStore::mapJob)
                .list();
    }

    @Override
    public List<CollectionLogView> logs(int limit) {
        return jdbcClient.sql("""
                SELECT id, source_code, status, trigger, fetched_count, new_count,
                       duplicate_count, attempted_count, succeeded_count, failed_count,
                       excluded_count, failure_reasons, failure_reason, started_at, finished_at
                FROM collect_job_log
                ORDER BY started_at DESC
                LIMIT :limit
                """)
                .param("limit", limit)
                .query(JdbcCollectionJobStore::mapLog)
                .list();
    }

    private static CollectionJobView mapJob(ResultSet rs, int rowNum) throws SQLException {
        return new CollectionJobView(
                rs.getLong("id"),
                rs.getString("source"),
                rs.getString("status"),
                rs.getObject("requested_at", OffsetDateTime.class),
                rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class),
                rs.getString("message"),
                rs.getString("result_json"));
    }

    private static CollectionLogView mapLog(ResultSet rs, int rowNum) throws SQLException {
        return new CollectionLogView(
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
                rs.getString("failure_reasons"),
                rs.getString("failure_reason"),
                rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class));
    }
}
