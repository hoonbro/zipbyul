package com.jipbyul.api.margin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.margin.adapter.out.jdbc.JdbcAnnouncementClassificationReviewStore;
import com.jipbyul.api.margin.application.api.AnnouncementClassificationReviewResult;
import com.jipbyul.api.margin.application.service.AnnouncementClassificationReviewService;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AnnouncementClassificationReviewPostgresTest extends PostgresIntegrationTestSupport {

    private record Seed(long announcementId, UUID projectId) {}

    private Seed seedCandidate() {
        UUID suffix = UUID.randomUUID();
        UUID projectId = jdbcClient.sql("""
                INSERT INTO housing_project
                    (project_key, property_type, identity_status, identity_source)
                VALUES (:key, 'APARTMENT', 'VERIFIED', 'TEST')
                RETURNING id
                """)
                .param("key", "classification-project-" + suffix)
                .query(UUID.class)
                .single();
        UUID complexId = jdbcClient.sql("""
                INSERT INTO housing_complex_canonical
                    (property_type, identity_status, identity_source)
                VALUES ('APARTMENT', 'VERIFIED', 'TEST')
                RETURNING id
                """)
                .query(UUID.class)
                .single();
        jdbcClient.sql("""
                INSERT INTO housing_project_revision
                    (project_id, bjd_code, exact_address, latitude, longitude,
                     planned_move_in_ym, occupancy_state, identity_status,
                     identity_source, known_at)
                VALUES (:projectId, '1168000000', '서울 강남구 분류로 1',
                        37.500000, 127.000000, '2024-03', 'POST_OCCUPANCY',
                        'VERIFIED', 'TEST', now())
                """)
                .param("projectId", projectId)
                .update();
        jdbcClient.sql("""
                INSERT INTO housing_complex_revision
                    (complex_id, bjd_code, exact_address, latitude, longitude,
                     approval_date, household_count, identity_status,
                     identity_source, known_at)
                VALUES (:complexId, '1168000000', '서울 강남구 분류로 1',
                        37.500000, 127.000000, '2024-03-01', 300,
                        'VERIFIED', 'TEST', now())
                """)
                .param("complexId", complexId)
                .update();
        jdbcClient.sql("""
                INSERT INTO housing_project_complex_crosswalk_revision
                    (project_id, complex_id, crosswalk_status, identity_source,
                     known_at, reviewed_by, reviewed_at)
                VALUES (:projectId, :complexId, 'VERIFIED', 'TEST',
                        now(), 'tester', now())
                """)
                .param("projectId", projectId)
                .param("complexId", complexId)
                .update();
        long announcementId = jdbcClient.sql("""
                INSERT INTO housing_announcements
                    (source_code, source_ref_id, title, gu_name, summary_json,
                     dedup_hash, property_type, project_id)
                VALUES ('APPLYHOME_UNRANKED', :sourceRef, '분류 검토 테스트',
                        '강남구', '{}'::jsonb, :dedupHash, 'APARTMENT', :projectId)
                RETURNING id
                """)
                .param("sourceRef", "classification-" + suffix)
                .param("dedupHash", "classification-" + suffix)
                .param("projectId", projectId)
                .query(Long.class)
                .single();
        return new Seed(announcementId, projectId);
    }

    @Test
    void listsVerifiedCrosswalkAnnouncementsWithoutClassification() {
        Seed seed = seedCandidate();
        var service = new AnnouncementClassificationReviewService(
                new JdbcAnnouncementClassificationReviewStore(jdbcClient));

        var candidate = service.candidates(200).stream()
                .filter(item -> item.announcementId() == seed.announcementId())
                .findFirst()
                .orElseThrow();

        assertThat(candidate.projectId()).isEqualTo(seed.projectId().toString());
        assertThat(candidate.propertyInterest()).isEqualTo("UNKNOWN");
        assertThat(candidate.occupancyState()).isEqualTo("UNKNOWN");
        assertThat(candidate.hasCoordinates()).isTrue();
        assertThat(candidate.classificationRevisionId()).isNull();
    }

    @Test
    void issuesIdempotentClassificationReviewCommand() {
        Seed seed = seedCandidate();
        var service = new AnnouncementClassificationReviewService(
                new JdbcAnnouncementClassificationReviewStore(jdbcClient));

        AnnouncementClassificationReviewResult result = service.review(
                seed.announcementId(),
                null,
                "completed_ownership",
                "remainder",
                "post_occupancy",
                "사용승인일과 공고 원문 확인",
                "tester");
        AnnouncementClassificationReviewResult again = service.review(
                seed.announcementId(),
                null,
                "COMPLETED_OWNERSHIP",
                "REMAINDER",
                "POST_OCCUPANCY",
                "재확인",
                "tester-2");

        assertThat(result.status()).isEqualTo("PENDING");
        assertThat(again.commandId()).isEqualTo(result.commandId());
        var command = jdbcClient.sql("""
                SELECT command_type, target_type, target_announcement_id,
                       expected_revision_id,
                       payload->>'propertyInterest' AS property_interest,
                       requested_by, request_reason
                FROM margin_review_command
                WHERE id=:id
                """)
                .param("id", result.commandId())
                .query((rs, rowNum) -> java.util.Map.of(
                        "commandType", rs.getString("command_type"),
                        "targetType", rs.getString("target_type"),
                        "announcementId", rs.getLong("target_announcement_id"),
                        "propertyInterest", rs.getString("property_interest"),
                        "requestedBy", rs.getString("requested_by"),
                        "reason", rs.getString("request_reason")))
                .single();
        assertThat(command)
                .containsEntry("commandType", "ANNOUNCEMENT_CLASSIFICATION_REVIEW")
                .containsEntry("targetType", "ANNOUNCEMENT_CLASSIFICATION")
                .containsEntry("announcementId", seed.announcementId())
                .containsEntry("requestedBy", "tester")
                .containsEntry("propertyInterest", "COMPLETED_OWNERSHIP");
    }

    @Test
    void rejectsUnsupportedClassification() {
        Seed seed = seedCandidate();
        var service = new AnnouncementClassificationReviewService(
                new JdbcAnnouncementClassificationReviewStore(jdbcClient));

        assertThatThrownBy(() -> service.review(
                seed.announcementId(),
                null,
                "MAYBE",
                "REMAINDER",
                "POST_OCCUPANCY",
                "근거",
                "tester"))
                .isInstanceOf(ApiException.class);
    }
}
