package com.jipbyul.api.margin.adapter.out.jdbc;

import com.jipbyul.api.margin.application.api.ComplexIdentityCandidate;
import com.jipbyul.api.margin.application.api.ComplexIdentityReviewResult;
import com.jipbyul.api.margin.application.api.ReviewedComplex;
import com.jipbyul.api.margin.application.port.out.ComplexIdentityReviewStore;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcComplexIdentityReviewStore implements ComplexIdentityReviewStore {

    private final JdbcClient jdbcClient;

    public JdbcComplexIdentityReviewStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * 평가에 실제로 쓸 수 있는 단지만 후보로 올린다. 좌표·사용승인일·세대수가 비면 Phase 2 로더가
     * TARGET_ATTRIBUTES_INCOMPLETE로 떨어뜨리고, 매칭 키가 모호하면 승인해도 붙일 수 있는 실거래가 없다.
     * 승인 시 실제로 연결될 거래 건수를 세어 많은 단지부터 검토하도록 정렬한다.
     */
    @Override
    public List<ComplexIdentityCandidate> candidates(int limit) {
        return jdbcClient.sql("""
                WITH head AS (
                    SELECT DISTINCT ON (r.complex_id) r.*
                    FROM housing_complex_revision r
                    WHERE NOT EXISTS (
                        SELECT 1 FROM housing_complex_revision n
                        WHERE n.supersedes_revision_id = r.id
                    )
                    ORDER BY r.complex_id, r.known_at DESC, r.id DESC
                )
                SELECT h.id AS revision_id, h.complex_id::text AS complex_id,
                       h.display_name, h.exact_address, key.gu_name,
                       h.approval_date, h.household_count,
                       (h.latitude IS NOT NULL) AS has_coordinates,
                       g.status AS geocode_status,
                       CASE WHEN key.jibun_unique THEN 'JIBUN' ELSE 'NAME' END AS match_key,
                       CASE WHEN key.jibun_unique
                            THEN key.dong_name || ' ' || key.jibun
                            ELSE key.complex_norm END AS match_value,
                       linkable.count AS linkable_transaction_count,
                       linkable.last_contract_date,
                       pending.status AS pending_command_status
                FROM head h
                JOIN margin_complex_match_key key ON key.complex_id = h.complex_id
                LEFT JOIN housing_complex_geocode_status g ON g.complex_id = h.complex_id
                LEFT JOIN LATERAL (
                    SELECT count(*) AS count, max(tx.contract_date) AS last_contract_date
                    FROM real_estate_transactions tx
                    WHERE tx.gu_name = key.gu_name
                      AND CASE
                        WHEN nullif(tx.jibun, '') IS NOT NULL THEN
                          key.jibun_unique AND tx.dong_name = key.dong_name
                            AND tx.jibun = key.jibun
                        ELSE
                          key.name_unique
                            AND regexp_replace(
                                  regexp_replace(
                                    tx.complex_name, '\\([^)]*\\)', '', 'g'),
                                  '[[:space:]]', '', 'g'
                                ) = key.complex_norm
                      END
                ) linkable ON true
                LEFT JOIN LATERAL (
                    SELECT c.status FROM margin_review_command c
                    WHERE c.command_type = 'COMPLEX_IDENTITY_REVIEW'
                      AND c.target_complex_id = h.complex_id
                      AND c.status IN ('PENDING', 'RUNNING')
                    ORDER BY c.id DESC LIMIT 1
                ) pending ON true
                WHERE h.identity_status = 'UNVERIFIED'
                  AND h.latitude IS NOT NULL
                  AND h.approval_date IS NOT NULL
                  AND h.household_count IS NOT NULL
                  AND (key.jibun_unique OR key.name_unique)
                  AND linkable.count > 0
                ORDER BY linkable.count DESC, h.complex_id
                LIMIT :limit
                """)
                .param("limit", limit)
                .query((rs, rowNum) -> new ComplexIdentityCandidate(
                        rs.getLong("revision_id"),
                        rs.getString("complex_id"),
                        rs.getString("display_name"),
                        rs.getString("exact_address"),
                        rs.getString("gu_name"),
                        rs.getObject("approval_date", LocalDate.class),
                        (Integer) rs.getObject("household_count"),
                        rs.getBoolean("has_coordinates"),
                        rs.getString("geocode_status"),
                        rs.getString("match_key"),
                        rs.getString("match_value"),
                        (Long) rs.getObject("linkable_transaction_count"),
                        rs.getObject("last_contract_date", LocalDate.class),
                        rs.getString("pending_command_status")))
                .list();
    }

    /**
     * 이미 결정된 단지. 연결된 실거래 수는 매칭 키로 다시 유도하지 않고 실제 {@code complex_id}
     * 연결을 세므로, 승인을 철회했을 때 해제될 건수와 정확히 일치한다.
     */
    @Override
    public List<ReviewedComplex> reviewed(int limit) {
        return jdbcClient.sql("""
                WITH head AS (
                    SELECT DISTINCT ON (r.complex_id) r.*
                    FROM housing_complex_revision r
                    WHERE NOT EXISTS (
                        SELECT 1 FROM housing_complex_revision n
                        WHERE n.supersedes_revision_id = r.id
                    )
                    ORDER BY r.complex_id, r.known_at DESC, r.id DESC
                ), linked AS (
                    SELECT complex_id, count(*) AS count
                    FROM real_estate_transactions
                    WHERE complex_id IS NOT NULL
                    GROUP BY complex_id
                )
                SELECT h.id AS revision_id, h.complex_id::text AS complex_id,
                       h.display_name, h.exact_address, rc.gu_name,
                       h.approval_date, h.household_count,
                       h.identity_status, h.identity_source,
                       COALESCE(linked.count, 0) AS linked_transaction_count,
                       pending.status AS pending_command_status
                FROM head h
                LEFT JOIN linked ON linked.complex_id = h.complex_id
                LEFT JOIN region_code rc ON rc.bjd_code = h.bjd_code
                LEFT JOIN LATERAL (
                    SELECT c.status FROM margin_review_command c
                    WHERE c.command_type = 'COMPLEX_IDENTITY_REVIEW'
                      AND c.target_complex_id = h.complex_id
                      AND c.status IN ('PENDING', 'RUNNING')
                    ORDER BY c.id DESC LIMIT 1
                ) pending ON true
                WHERE h.identity_status <> 'UNVERIFIED'
                ORDER BY linked_transaction_count DESC, h.complex_id
                LIMIT :limit
                """)
                .param("limit", limit)
                .query((rs, rowNum) -> new ReviewedComplex(
                        rs.getLong("revision_id"),
                        rs.getString("complex_id"),
                        rs.getString("display_name"),
                        rs.getString("exact_address"),
                        rs.getString("gu_name"),
                        rs.getObject("approval_date", LocalDate.class),
                        (Integer) rs.getObject("household_count"),
                        rs.getString("identity_status"),
                        rs.getString("identity_source"),
                        (Long) rs.getObject("linked_transaction_count"),
                        rs.getString("pending_command_status")))
                .list();
    }

    @Override
    public ComplexIdentityReviewResult issue(
            String complexId,
            long expectedRevisionId,
            String decision,
            String reason,
            String reviewer) {
        String idempotencyKey =
                "complex-identity:" + complexId + ":" + expectedRevisionId + ":" + decision;
        Long id = jdbcClient.sql("""
                INSERT INTO margin_review_command
                    (command_type, target_type, target_complex_id,
                     expected_revision_id, payload, idempotency_key,
                     requested_by, requested_by_issuer, request_reason)
                VALUES ('COMPLEX_IDENTITY_REVIEW', 'COMPLEX',
                        :complexId::uuid, :expectedRevisionId,
                        jsonb_build_object('decision', :decision), :idempotencyKey,
                        :reviewer, 'admin-console', :reason)
                ON CONFLICT (idempotency_key) DO NOTHING
                RETURNING id
                """)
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
            return jdbcClient.sql(
                    "SELECT id, status FROM margin_review_command WHERE idempotency_key = :k")
                    .param("k", idempotencyKey)
                    .query((rs, rowNum) -> new ComplexIdentityReviewResult(
                            rs.getLong("id"), rs.getString("status")))
                    .single();
        }
        return new ComplexIdentityReviewResult(id, "PENDING");
    }
}
