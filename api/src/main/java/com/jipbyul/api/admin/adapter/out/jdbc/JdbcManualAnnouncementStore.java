package com.jipbyul.api.admin.adapter.out.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.admin.application.api.ManualAnnouncementCommand;
import com.jipbyul.api.admin.application.api.ManualAnnouncementQueueView;
import com.jipbyul.api.admin.application.port.out.ManualAnnouncementStore;
import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcManualAnnouncementStore implements ManualAnnouncementStore {

    private static final String QUEUE_COLUMNS =
            "id, status, announcement_id, message, requested_at, processed_at, "
                    + "payload ->> 'title' AS title, "
                    + "payload ->> 'supplyType' AS supply_type, "
                    + "payload ->> 'guName' AS gu_name";

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public JdbcManualAnnouncementStore(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public ManualAnnouncementQueueView enqueue(ManualAnnouncementCommand command, String status) {
        return jdbcClient.sql("""
                INSERT INTO manual_announcement_queue (payload, status)
                VALUES (:payload::jsonb, :status)
                RETURNING
                """ + QUEUE_COLUMNS)
                .param("payload", serialize(command))
                .param("status", status)
                .query(JdbcManualAnnouncementStore::map)
                .single();
    }

    @Override
    public Optional<ManualAnnouncementCommand> findDraft(long id) {
        return jdbcClient.sql("""
                SELECT payload::text
                FROM manual_announcement_queue
                WHERE id = :id AND status = 'DRAFT'
                """)
                .param("id", id)
                .query(String.class)
                .optional()
                .map(this::deserialize);
    }

    @Override
    public Optional<ManualAnnouncementQueueView> publish(long id) {
        return jdbcClient.sql("""
                UPDATE manual_announcement_queue
                SET status = 'PENDING',
                    message = NULL,
                    announcement_id = NULL,
                    requested_at = now(),
                    processed_at = NULL
                WHERE id = :id AND status = 'DRAFT'
                RETURNING
                """ + QUEUE_COLUMNS)
                .param("id", id)
                .query(JdbcManualAnnouncementStore::map)
                .optional();
    }

    @Override
    public List<ManualAnnouncementQueueView> list(int limit) {
        return jdbcClient.sql("""
                SELECT
                """ + QUEUE_COLUMNS + "\n" + """
                FROM manual_announcement_queue
                ORDER BY requested_at DESC
                LIMIT :limit
                """)
                .param("limit", limit)
                .query(JdbcManualAnnouncementStore::map)
                .list();
    }

    @Override
    public boolean regionExists(String guName) {
        return jdbcClient.sql("SELECT EXISTS(SELECT 1 FROM region_code WHERE gu_name = :gu)")
                .param("gu", guName)
                .query(Boolean.class)
                .single();
    }

    private String serialize(ManualAnnouncementCommand command) {
        try {
            return objectMapper.writeValueAsString(command);
        } catch (JsonProcessingException e) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "입력 직렬화에 실패했습니다.");
        }
    }

    private ManualAnnouncementCommand deserialize(String payload) {
        try {
            return objectMapper.readValue(payload, ManualAnnouncementCommand.class);
        } catch (JsonProcessingException e) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "임시저장 입력을 읽을 수 없습니다.");
        }
    }

    private static ManualAnnouncementQueueView map(ResultSet rs, int rowNum) throws SQLException {
        return new ManualAnnouncementQueueView(
                rs.getLong("id"),
                rs.getString("status"),
                rs.getObject("announcement_id", Long.class),
                rs.getString("message"),
                rs.getObject("requested_at", OffsetDateTime.class),
                rs.getObject("processed_at", OffsetDateTime.class),
                rs.getString("title"),
                rs.getString("supply_type"),
                rs.getString("gu_name"));
    }
}
