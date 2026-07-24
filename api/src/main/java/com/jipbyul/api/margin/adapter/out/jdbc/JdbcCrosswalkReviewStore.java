package com.jipbyul.api.margin.adapter.out.jdbc;

import com.jipbyul.api.margin.application.api.CrosswalkCandidate;
import com.jipbyul.api.margin.application.api.CrosswalkReviewResult;
import com.jipbyul.api.margin.application.port.out.CrosswalkReviewStore;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcCrosswalkReviewStore implements CrosswalkReviewStore {

    private final JdbcClient jdbcClient;

    public JdbcCrosswalkReviewStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    private static Double toDouble(BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }

    @Override
    public java.util.List<CrosswalkCandidate> candidates(int limit) {
        return jdbcClient.sql("""
                SELECT x.id AS revision_id, x.project_id::text AS project_id,
                       x.complex_id::text AS complex_id,
                       (SELECT a.title FROM housing_announcements a
                        WHERE a.project_id = x.project_id ORDER BY a.id LIMIT 1) AS project_label,
                       pr.exact_address AS project_address, pr.latitude AS project_lat,
                       pr.longitude AS project_lng, pr.planned_move_in_ym,
                       cr.exact_address AS complex_address, cr.latitude AS complex_lat,
                       cr.longitude AS complex_lng, cr.approval_date, cr.household_count,
                       CASE WHEN pr.location IS NOT NULL AND cr.location IS NOT NULL
                            THEN round(ST_Distance(pr.location::geography, cr.location::geography))::int
                       END AS distance_m
                FROM housing_project_complex_crosswalk_revision x
                LEFT JOIN LATERAL (
                    SELECT * FROM housing_project_revision r
                    WHERE r.project_id = x.project_id
                    ORDER BY r.known_at DESC, r.id DESC LIMIT 1
                ) pr ON true
                LEFT JOIN LATERAL (
                    SELECT * FROM housing_complex_revision r
                    WHERE r.complex_id = x.complex_id
                    ORDER BY r.known_at DESC, r.id DESC LIMIT 1
                ) cr ON true
                WHERE x.crosswalk_status = 'UNVERIFIED'
                  AND NOT EXISTS (
                      SELECT 1 FROM housing_project_complex_crosswalk_revision n
                      WHERE n.supersedes_revision_id = x.id
                  )
                ORDER BY distance_m NULLS LAST, x.id
                LIMIT :limit
                """)
                .param("limit", limit)
                .query((rs, rowNum) -> new CrosswalkCandidate(
                        rs.getLong("revision_id"),
                        rs.getString("project_id"),
                        rs.getString("complex_id"),
                        rs.getString("project_label"),
                        rs.getString("project_address"),
                        toDouble(rs.getBigDecimal("project_lat")),
                        toDouble(rs.getBigDecimal("project_lng")),
                        rs.getString("planned_move_in_ym"),
                        rs.getString("complex_address"),
                        toDouble(rs.getBigDecimal("complex_lat")),
                        toDouble(rs.getBigDecimal("complex_lng")),
                        rs.getObject("approval_date", LocalDate.class),
                        (Integer) rs.getObject("household_count"),
                        (Integer) rs.getObject("distance_m")))
                .list();
    }

    @Override
    public CrosswalkReviewResult issue(
            String projectId,
            String complexId,
            long expectedRevisionId,
            String decision,
            String reason,
            String reviewer) {
        String idempotencyKey =
                "crosswalk:" + projectId + ":" + complexId + ":" + expectedRevisionId + ":" + decision;
        Long id = jdbcClient.sql("""
                INSERT INTO margin_review_command
                    (command_type, target_type, target_project_id, target_complex_id,
                     expected_revision_id, payload, idempotency_key,
                     requested_by, requested_by_issuer, request_reason)
                VALUES ('PROJECT_COMPLEX_CROSSWALK_REVIEW', 'PROJECT_COMPLEX_CROSSWALK',
                        :projectId::uuid, :complexId::uuid, :expectedRevisionId,
                        jsonb_build_object('decision', :decision), :idempotencyKey,
                        :reviewer, 'admin-console', :reason)
                ON CONFLICT (idempotency_key) DO NOTHING
                RETURNING id
                """)
                .param("projectId", projectId)
                .param("complexId", complexId)
                .param("expectedRevisionId", expectedRevisionId)
                .param("decision", decision)
                .param("idempotencyKey", idempotencyKey)
                .param("reviewer", reviewer)
                .param("reason", reason)
                .query(Long.class)
                .optional()
                .orElse(null);
        if (id == null) {
            // 같은 결정이 이미 발행됨(멱등) — 기존 커맨드 상태를 돌려준다.
            var existing = jdbcClient.sql(
                    "SELECT id, status FROM margin_review_command WHERE idempotency_key = :k")
                    .param("k", idempotencyKey)
                    .query((rs, rowNum) -> new CrosswalkReviewResult(
                            rs.getLong("id"), rs.getString("status")))
                    .single();
            return existing;
        }
        return new CrosswalkReviewResult(id, "PENDING");
    }
}
