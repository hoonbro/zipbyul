package com.jipbyul.api.margin.adapter.out.jdbc;

import com.jipbyul.api.margin.application.api.AnnouncementClassificationCandidate;
import com.jipbyul.api.margin.application.api.AnnouncementClassificationReviewResult;
import com.jipbyul.api.margin.application.port.out.AnnouncementClassificationReviewStore;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAnnouncementClassificationReviewStore
        implements AnnouncementClassificationReviewStore {

    private final JdbcClient jdbcClient;

    public JdbcAnnouncementClassificationReviewStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public List<AnnouncementClassificationCandidate> candidates(int limit) {
        return jdbcClient.sql("""
                SELECT announcement.id AS announcement_id,
                       announcement.project_id::text AS project_id,
                       announcement.title, announcement.source_code, announcement.gu_name,
                       classification.id AS classification_revision_id,
                       COALESCE(classification.property_interest, 'UNKNOWN') AS property_interest,
                       COALESCE(classification.resupply_reason, 'UNKNOWN') AS resupply_reason,
                       COALESCE(classification.occupancy_state, 'UNKNOWN') AS occupancy_state,
                       project_revision.exact_address AS project_address,
                       project_revision.planned_move_in_ym,
                       complex_revision.exact_address AS complex_address,
                       complex_revision.approval_date,
                       complex_revision.household_count,
                       (complex_revision.latitude IS NOT NULL
                        AND complex_revision.longitude IS NOT NULL) AS has_coordinates,
                       COALESCE(units.active_unit_count, 0) AS active_unit_count,
                       pending.status AS pending_command_status
                FROM housing_announcements announcement
                JOIN LATERAL (
                    SELECT crosswalk.complex_id
                    FROM housing_project_complex_crosswalk_revision crosswalk
                    WHERE crosswalk.project_id=announcement.project_id
                      AND crosswalk.crosswalk_status='VERIFIED'
                      AND NOT EXISTS (
                          SELECT 1
                          FROM housing_project_complex_crosswalk_revision next_revision
                          WHERE next_revision.supersedes_revision_id=crosswalk.id
                      )
                    ORDER BY crosswalk.known_at DESC, crosswalk.id DESC
                    LIMIT 1
                ) verified_crosswalk ON true
                LEFT JOIN LATERAL (
                    SELECT revision.*
                    FROM housing_announcement_classification_revision revision
                    WHERE revision.announcement_id=announcement.id
                      AND NOT EXISTS (
                          SELECT 1
                          FROM housing_announcement_classification_revision next_revision
                          WHERE next_revision.supersedes_revision_id=revision.id
                      )
                    ORDER BY revision.known_at DESC, revision.id DESC
                    LIMIT 1
                ) classification ON true
                LEFT JOIN LATERAL (
                    SELECT revision.*
                    FROM housing_project_revision revision
                    WHERE revision.project_id=announcement.project_id
                    ORDER BY revision.known_at DESC, revision.id DESC
                    LIMIT 1
                ) project_revision ON true
                LEFT JOIN LATERAL (
                    SELECT revision.*
                    FROM housing_complex_revision revision
                    WHERE revision.complex_id=verified_crosswalk.complex_id
                    ORDER BY revision.known_at DESC, revision.id DESC
                    LIMIT 1
                ) complex_revision ON true
                LEFT JOIN LATERAL (
                    SELECT count(*)::int AS active_unit_count
                    FROM (
                        SELECT DISTINCT ON (revision.announcement_unit_id)
                               revision.revision_action
                        FROM announcement_unit_revision revision
                        WHERE revision.announcement_id=announcement.id
                        ORDER BY revision.announcement_unit_id, revision.known_at DESC,
                                 revision.revision_no DESC, revision.id DESC
                    ) latest_unit
                    WHERE latest_unit.revision_action='UPSERT'
                ) units ON true
                LEFT JOIN LATERAL (
                    SELECT command.status
                    FROM margin_review_command command
                    WHERE command.command_type='ANNOUNCEMENT_CLASSIFICATION_REVIEW'
                      AND command.target_announcement_id=announcement.id
                      AND command.status IN ('PENDING', 'RUNNING')
                    ORDER BY command.id DESC
                    LIMIT 1
                ) pending ON true
                WHERE announcement.project_id IS NOT NULL
                  AND (
                      classification.id IS NULL
                      OR classification.property_interest='UNKNOWN'
                      OR classification.resupply_reason='UNKNOWN'
                      OR classification.occupancy_state='UNKNOWN'
                  )
                ORDER BY
                    (complex_revision.latitude IS NOT NULL
                     AND complex_revision.longitude IS NOT NULL) DESC,
                    announcement.id
                LIMIT :limit
                """)
                .param("limit", limit)
                .query((rs, rowNum) -> new AnnouncementClassificationCandidate(
                        rs.getLong("announcement_id"),
                        rs.getString("project_id"),
                        rs.getString("title"),
                        rs.getString("source_code"),
                        rs.getString("gu_name"),
                        (Long) rs.getObject("classification_revision_id"),
                        rs.getString("property_interest"),
                        rs.getString("resupply_reason"),
                        rs.getString("occupancy_state"),
                        rs.getString("project_address"),
                        rs.getString("planned_move_in_ym"),
                        rs.getString("complex_address"),
                        rs.getObject("approval_date", LocalDate.class),
                        (Integer) rs.getObject("household_count"),
                        rs.getBoolean("has_coordinates"),
                        rs.getInt("active_unit_count"),
                        rs.getString("pending_command_status")))
                .list();
    }

    @Override
    public AnnouncementClassificationReviewResult issue(
            long announcementId,
            Long expectedRevisionId,
            String propertyInterest,
            String resupplyReason,
            String occupancyState,
            String reason,
            String reviewer) {
        String revisionKey = expectedRevisionId == null ? "none" : expectedRevisionId.toString();
        String idempotencyKey = String.join(
                ":",
                "classification",
                Long.toString(announcementId),
                revisionKey,
                propertyInterest,
                resupplyReason,
                occupancyState);
        Long id = jdbcClient.sql("""
                INSERT INTO margin_review_command
                    (command_type, target_type, target_announcement_id,
                     expected_revision_id, payload, idempotency_key,
                     requested_by, requested_by_issuer, request_reason)
                VALUES ('ANNOUNCEMENT_CLASSIFICATION_REVIEW', 'ANNOUNCEMENT_CLASSIFICATION',
                        :announcementId, :expectedRevisionId,
                        jsonb_build_object(
                            'propertyInterest', :propertyInterest,
                            'resupplyReason', :resupplyReason,
                            'occupancyState', :occupancyState
                        ),
                        :idempotencyKey, :reviewer, 'admin-console', :reason)
                ON CONFLICT (idempotency_key) DO NOTHING
                RETURNING id
                """)
                .param("announcementId", announcementId)
                .param("expectedRevisionId", expectedRevisionId)
                .param("propertyInterest", propertyInterest)
                .param("resupplyReason", resupplyReason)
                .param("occupancyState", occupancyState)
                .param("idempotencyKey", idempotencyKey)
                .param("reviewer", reviewer)
                .param("reason", reason)
                .query(Long.class)
                .optional()
                .orElse(null);
        if (id == null) {
            return jdbcClient.sql("""
                    SELECT id, status
                    FROM margin_review_command
                    WHERE idempotency_key=:idempotencyKey
                    """)
                    .param("idempotencyKey", idempotencyKey)
                    .query((rs, rowNum) -> new AnnouncementClassificationReviewResult(
                            rs.getLong("id"), rs.getString("status")))
                    .single();
        }
        return new AnnouncementClassificationReviewResult(id, "PENDING");
    }
}
