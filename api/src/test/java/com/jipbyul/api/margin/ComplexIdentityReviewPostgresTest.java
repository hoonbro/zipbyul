package com.jipbyul.api.margin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.margin.adapter.out.jdbc.JdbcComplexIdentityReviewStore;
import com.jipbyul.api.margin.application.api.ComplexIdentityReviewResult;
import com.jipbyul.api.margin.application.service.ComplexIdentityReviewService;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ComplexIdentityReviewPostgresTest extends PostgresIntegrationTestSupport {

    private record Seed(UUID complexId, long revisionId) {}

    /** UNVERIFIED head revision + 유일 지번 키 + 그 지번의 실거래가 있는 단지 후보를 만든다. */
    private Seed seedCandidate(boolean withCoordinates, int transactionCount) {
        String jibun = String.valueOf(Math.abs(UUID.randomUUID().hashCode() % 900000) + 1000);
        UUID complexId = jdbcClient.sql("""
                INSERT INTO housing_complex_canonical (property_type, identity_status, identity_source)
                VALUES ('APARTMENT', 'UNVERIFIED', 'TEST') RETURNING id
                """).query(UUID.class).single();
        long revisionId = jdbcClient.sql("""
                INSERT INTO housing_complex_revision
                    (complex_id, bjd_code, exact_address, display_name, latitude, longitude,
                     approval_date, household_count, identity_status, identity_source, known_at)
                VALUES (:cid, '1168000000', '서울특별시 강남구 역삼동 ' || :jibun, '테스트단지',
                        :lat, :lng, '2024-03-01', 500, 'UNVERIFIED', 'TEST', now())
                RETURNING id
                """)
                .param("cid", complexId)
                .param("jibun", jibun)
                .param("lat", withCoordinates ? new java.math.BigDecimal("37.500100") : null)
                .param("lng", withCoordinates ? new java.math.BigDecimal("127.000000") : null)
                .query(Long.class).single();
        for (int i = 0; i < transactionCount; i++) {
            jdbcClient.sql("""
                    INSERT INTO real_estate_transactions
                        (source_code, bjd_code, gu_name, dong_name, jibun, complex_name,
                         trade_type, area_m2, price_manwon, contract_date, first_seen_at,
                         dedup_hash, collected_at, source_occurrence, source_status, cancelled,
                         property_type, property_interest, identity_status)
                    VALUES ('MOLIT_APT_TRADE', '1168000000', '강남구', '역삼동', :jibun, '테스트단지',
                            'SALE', 84.9, 120000, '2026-01-10', now(), :hash, now(), 1,
                            'ACTIVE', false, 'APARTMENT', 'COMPLETED_OWNERSHIP', 'UNVERIFIED')
                    """)
                    .param("jibun", jibun)
                    .param("hash", UUID.randomUUID().toString())
                    .update();
        }
        return new Seed(complexId, revisionId);
    }

    @Test
    void listsUnverifiedCandidatesWithMatchKeyEvidence() {
        Seed seed = seedCandidate(true, 3);
        var service = new ComplexIdentityReviewService(new JdbcComplexIdentityReviewStore(jdbcClient));

        var candidate = service.candidates(200).stream()
                .filter(c -> c.revisionId() == seed.revisionId())
                .findFirst()
                .orElseThrow();

        assertThat(candidate.complexId()).isEqualTo(seed.complexId().toString());
        assertThat(candidate.guName()).isEqualTo("강남구");
        assertThat(candidate.approvalDate()).isEqualTo(java.time.LocalDate.of(2024, 3, 1));
        assertThat(candidate.householdCount()).isEqualTo(500);
        assertThat(candidate.hasCoordinates()).isTrue();
        // 지번이 자치구 안에서 유일하므로 identity급 키로 붙는다.
        assertThat(candidate.matchKey()).isEqualTo("JIBUN");
        assertThat(candidate.linkableTransactionCount()).isEqualTo(3L);
        assertThat(candidate.pendingCommandStatus()).isNull();
    }

    @Test
    void excludesCandidatesWhoseNameKeyCollapsesDistinctComplexes() {
        // 같은 자치구·법정동에 같은 이름의 다른 단지를 만들면 이름 키는 모호해진다.
        // 지번이 다르므로 각자 지번 키로는 여전히 후보가 된다 — 이름만으로 붙이지 않는지 본다.
        Seed first = seedCandidate(true, 2);
        Seed second = seedCandidate(true, 2);
        var service = new ComplexIdentityReviewService(new JdbcComplexIdentityReviewStore(jdbcClient));

        var candidates = service.candidates(200);
        var firstCandidate = candidates.stream()
                .filter(c -> c.revisionId() == first.revisionId()).findFirst().orElseThrow();
        var secondCandidate = candidates.stream()
                .filter(c -> c.revisionId() == second.revisionId()).findFirst().orElseThrow();

        assertThat(firstCandidate.matchKey()).isEqualTo("JIBUN");
        assertThat(secondCandidate.matchKey()).isEqualTo("JIBUN");
        // 이름이 같아도 서로의 거래를 흡수하지 않는다.
        assertThat(firstCandidate.linkableTransactionCount()).isEqualTo(2L);
        assertThat(secondCandidate.linkableTransactionCount()).isEqualTo(2L);
    }

    @Test
    void excludesCandidatesThatWouldFailTargetAttributeGate() {
        Seed seed = seedCandidate(false, 42);
        var service = new ComplexIdentityReviewService(new JdbcComplexIdentityReviewStore(jdbcClient));

        assertThat(service.candidates(200))
                .noneMatch(c -> c.revisionId() == seed.revisionId());
    }

    @Test
    void issuesVerifiedReviewCommandForCollectorToApply() {
        Seed seed = seedCandidate(true, 10);
        var service = new ComplexIdentityReviewService(new JdbcComplexIdentityReviewStore(jdbcClient));

        ComplexIdentityReviewResult result = service.review(
                seed.complexId().toString(), seed.revisionId(),
                "VERIFIED", "주소·사용승인일·세대수 대조 완료", "tester");

        assertThat(result.status()).isEqualTo("PENDING");
        var command = jdbcClient.sql("""
                SELECT command_type, target_type, target_complex_id::text cid,
                       expected_revision_id, payload->>'decision' decision, status, requested_by
                FROM margin_review_command WHERE id = :id
                """)
                .param("id", result.commandId())
                .query((rs, n) -> java.util.Map.of(
                        "command_type", rs.getString("command_type"),
                        "target_type", rs.getString("target_type"),
                        "cid", rs.getString("cid"),
                        "expected", rs.getLong("expected_revision_id"),
                        "decision", rs.getString("decision"),
                        "status", rs.getString("status"),
                        "requested_by", rs.getString("requested_by")))
                .single();
        assertThat(command).containsEntry("command_type", "COMPLEX_IDENTITY_REVIEW")
                .containsEntry("target_type", "COMPLEX")
                .containsEntry("cid", seed.complexId().toString())
                .containsEntry("expected", seed.revisionId())
                .containsEntry("decision", "VERIFIED")
                .containsEntry("status", "PENDING")
                .containsEntry("requested_by", "tester");

        // 멱등: 같은 결정 재발행은 같은 커맨드를 돌려준다
        ComplexIdentityReviewResult again = service.review(
                seed.complexId().toString(), seed.revisionId(), "VERIFIED", "재확인", "tester2");
        assertThat(again.commandId()).isEqualTo(result.commandId());
    }

    @Test
    void listsReviewedComplexesWithLinkedTransactionCountForCorrection() {
        Seed seed = seedCandidate(true, 4);
        // 승격과 연결이 끝난 상태를 흉내낸다(collector가 하는 일).
        jdbcClient.sql("""
                INSERT INTO housing_complex_revision
                    (complex_id, bjd_code, exact_address, display_name, latitude, longitude,
                     approval_date, household_count, identity_status, identity_source,
                     known_at, supersedes_revision_id)
                SELECT complex_id, bjd_code, exact_address, display_name, latitude, longitude,
                       approval_date, household_count, 'VERIFIED', 'REVIEW_COMMAND:test',
                       now(), id
                FROM housing_complex_revision WHERE id = :rev
                """).param("rev", seed.revisionId()).update();
        jdbcClient.sql("""
                UPDATE real_estate_transactions SET complex_id = :cid, identity_status = 'VERIFIED'
                WHERE gu_name = '강남구' AND dong_name = '역삼동'
                  AND jibun = (SELECT split_part(exact_address, ' ', 4)
                               FROM housing_complex_revision WHERE id = :rev)
                """).param("cid", seed.complexId()).param("rev", seed.revisionId()).update();

        var service = new ComplexIdentityReviewService(new JdbcComplexIdentityReviewStore(jdbcClient));
        var reviewed = service.reviewed(200).stream()
                .filter(r -> r.complexId().equals(seed.complexId().toString()))
                .findFirst()
                .orElseThrow();

        assertThat(reviewed.identityStatus()).isEqualTo("VERIFIED");
        // 철회 시 해제될 연결 건수를 그대로 보여준다.
        assertThat(reviewed.linkedTransactionCount()).isEqualTo(4L);
        // 정정 커맨드는 승격 이후의 head를 근거로 발행해야 한다.
        assertThat(reviewed.revisionId()).isNotEqualTo(seed.revisionId());
    }

    @Test
    void acceptsUnverifiedDecisionAsCorrection() {
        Seed seed = seedCandidate(true, 1);
        var service = new ComplexIdentityReviewService(new JdbcComplexIdentityReviewStore(jdbcClient));

        ComplexIdentityReviewResult result = service.review(
                seed.complexId().toString(), seed.revisionId(),
                "UNVERIFIED", "오승인 정정 — 다른 단지의 지번이었음", "tester");

        assertThat(result.status()).isEqualTo("PENDING");
        String decision = jdbcClient.sql(
                "SELECT payload->>'decision' FROM margin_review_command WHERE id = :id")
                .param("id", result.commandId())
                .query(String.class)
                .single();
        assertThat(decision).isEqualTo("UNVERIFIED");
    }

    @Test
    void rejectsInvalidDecision() {
        Seed seed = seedCandidate(true, 10);
        var service = new ComplexIdentityReviewService(new JdbcComplexIdentityReviewStore(jdbcClient));

        assertThatThrownBy(() -> service.review(
                seed.complexId().toString(), seed.revisionId(), "MAYBE", "근거", "tester"))
                .isInstanceOf(ApiException.class);
    }
}
