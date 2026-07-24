package com.jipbyul.api.margin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.margin.adapter.out.jdbc.JdbcCrosswalkReviewStore;
import com.jipbyul.api.margin.application.api.CrosswalkReviewResult;
import com.jipbyul.api.margin.application.service.CrosswalkReviewService;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CrosswalkReviewPostgresTest extends PostgresIntegrationTestSupport {

    private record Seed(UUID projectId, UUID complexId, long revisionId) {}

    private Seed seedUnverifiedCrosswalk() {
        UUID projectId = jdbcClient.sql("""
                INSERT INTO housing_project (project_key, property_type, identity_status, identity_source)
                VALUES (:key, 'APARTMENT', 'UNVERIFIED', 'TEST') RETURNING id
                """).param("key", "proj-" + UUID.randomUUID()).query(UUID.class).single();
        UUID complexId = jdbcClient.sql("""
                INSERT INTO housing_complex_canonical (property_type, identity_status, identity_source)
                VALUES ('APARTMENT', 'VERIFIED', 'TEST') RETURNING id
                """).query(UUID.class).single();
        jdbcClient.sql("""
                INSERT INTO housing_project_revision
                    (project_id, bjd_code, exact_address, latitude, longitude, planned_move_in_ym,
                     occupancy_state, identity_status, identity_source, known_at)
                VALUES (:pid, '1168000000', '서울 강남구 테스트로 1', 37.500000, 127.000000, '2026-06',
                        'PRE_OCCUPANCY', 'UNVERIFIED', 'TEST', now())
                """).param("pid", projectId).update();
        jdbcClient.sql("""
                INSERT INTO housing_complex_revision
                    (complex_id, bjd_code, exact_address, latitude, longitude, approval_date,
                     household_count, identity_status, identity_source, known_at)
                VALUES (:cid, '1168000000', '서울 강남구 테스트로 1', 37.500100, 127.000000, '2024-03-01',
                        500, 'VERIFIED', 'TEST', now())
                """).param("cid", complexId).update();
        long revisionId = jdbcClient.sql("""
                INSERT INTO housing_project_complex_crosswalk_revision
                    (project_id, complex_id, crosswalk_status, identity_source, known_at)
                VALUES (:pid, :cid, 'UNVERIFIED', 'TEST', now()) RETURNING id
                """).param("pid", projectId).param("cid", complexId).query(Long.class).single();
        return new Seed(projectId, complexId, revisionId);
    }

    @Test
    void listsUnverifiedCandidatesWithReviewEvidenceAndDistance() {
        Seed seed = seedUnverifiedCrosswalk();
        var service = new CrosswalkReviewService(new JdbcCrosswalkReviewStore(jdbcClient));

        var candidate = service.candidates(50).stream()
                .filter(c -> c.revisionId() == seed.revisionId())
                .findFirst()
                .orElseThrow();

        assertThat(candidate.projectId()).isEqualTo(seed.projectId().toString());
        assertThat(candidate.complexId()).isEqualTo(seed.complexId().toString());
        assertThat(candidate.approvalDate()).isEqualTo(java.time.LocalDate.of(2024, 3, 1));
        assertThat(candidate.householdCount()).isEqualTo(500);
        // 위도 0.0001도 차이 ≈ 11m
        assertThat(candidate.distanceMeters()).isBetween(8, 15);
    }

    @Test
    void issuesVerifiedReviewCommandForCollectorToApply() {
        Seed seed = seedUnverifiedCrosswalk();
        var service = new CrosswalkReviewService(new JdbcCrosswalkReviewStore(jdbcClient));

        CrosswalkReviewResult result = service.review(
                seed.projectId().toString(), seed.complexId().toString(), seed.revisionId(),
                "VERIFIED", "주소·좌표 일치, 사용승인 2024-03", "tester");

        assertThat(result.status()).isEqualTo("PENDING");
        var command = jdbcClient.sql("""
                SELECT command_type, target_type, target_project_id::text pid, target_complex_id::text cid,
                       expected_revision_id, payload->>'decision' decision, status, requested_by
                FROM margin_review_command WHERE id = :id
                """)
                .param("id", result.commandId())
                .query((rs, n) -> java.util.Map.of(
                        "command_type", rs.getString("command_type"),
                        "target_type", rs.getString("target_type"),
                        "pid", rs.getString("pid"),
                        "cid", rs.getString("cid"),
                        "expected", rs.getLong("expected_revision_id"),
                        "decision", rs.getString("decision"),
                        "status", rs.getString("status"),
                        "requested_by", rs.getString("requested_by")))
                .single();
        assertThat(command).containsEntry("command_type", "PROJECT_COMPLEX_CROSSWALK_REVIEW")
                .containsEntry("target_type", "PROJECT_COMPLEX_CROSSWALK")
                .containsEntry("pid", seed.projectId().toString())
                .containsEntry("cid", seed.complexId().toString())
                .containsEntry("expected", seed.revisionId())
                .containsEntry("decision", "VERIFIED")
                .containsEntry("status", "PENDING")
                .containsEntry("requested_by", "tester");

        // 멱등: 같은 결정 재발행은 같은 커맨드를 돌려준다
        CrosswalkReviewResult again = service.review(
                seed.projectId().toString(), seed.complexId().toString(), seed.revisionId(),
                "VERIFIED", "재확인", "tester2");
        assertThat(again.commandId()).isEqualTo(result.commandId());
    }

    @Test
    void rejectsInvalidDecision() {
        Seed seed = seedUnverifiedCrosswalk();
        var service = new CrosswalkReviewService(new JdbcCrosswalkReviewStore(jdbcClient));

        assertThatThrownBy(() -> service.review(
                seed.projectId().toString(), seed.complexId().toString(), seed.revisionId(),
                "MAYBE", "근거", "tester"))
                .isInstanceOf(ApiException.class);
    }
}
