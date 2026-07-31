package com.jipbyul.api.margin;

import static org.assertj.core.api.Assertions.assertThat;

import com.jipbyul.api.margin.adapter.out.jdbc.JdbcShadowMarginQueryStore;
import com.jipbyul.api.margin.application.service.PrivateMarginViewService;
import com.jipbyul.api.margin.application.service.ShadowMarginQueryService;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ShadowMarginQueryPostgresTest extends PostgresIntegrationTestSupport {

    @Test
    void readsOnlyShadowPublicationSnapshotAndComparableEvidence() {
        String ref = "shadow-api-" + UUID.randomUUID();
        long announcementId = jdbcClient.sql("""
                INSERT INTO housing_announcements
                    (source_code, source_ref_id, title, dedup_hash, property_type)
                VALUES ('APPLYHOME_APT', :ref, 'SHADOW 조회 테스트',
                        md5(:ref) || md5(:ref), 'APARTMENT')
                RETURNING id
                """)
                .param("ref", ref)
                .query(Long.class)
                .single();
        long unitId = jdbcClient.sql("""
                INSERT INTO announcement_unit
                    (announcement_id, house_type, area_m2, supply_count,
                     supply_amount_manwon, dedup_hash)
                VALUES (:announcementId, '084.0000', 84, 5, 70000,
                        md5(:unitRef) || md5(:unitRef))
                RETURNING id
                """)
                .param("announcementId", announcementId)
                .param("unitRef", ref + "-unit")
                .query(Long.class)
                .single();
        long unitRevisionId = jdbcClient.sql("""
                INSERT INTO announcement_unit_revision
                    (announcement_id, announcement_unit_id, revision_no,
                     house_type, exclusive_area_m2, supply_count,
                     known_at, revision_action)
                VALUES (:announcementId, :unitId, 1, '084.0000', 84, 5,
                        now(), 'UPSERT')
                RETURNING id
                """)
                .param("announcementId", announcementId)
                .param("unitId", unitId)
                .query(Long.class)
                .single();
        long transactionId = jdbcClient.sql("""
                INSERT INTO real_estate_transactions
                    (source_code, source_item_key, source_occurrence, bjd_code,
                     gu_name, trade_type, area_m2, price_manwon, contract_date,
                     contract_month, dedup_hash, property_type, property_interest,
                     identity_status, source_status)
                VALUES ('MOLIT_APT_TRADE', :txRef, 1, '1168010100', '강남구',
                        'SALE', 84, 100000, '2026-05-01', '2026-05',
                        md5(:txRef) || md5(:txRef), 'APARTMENT',
                        'COMPLETED_OWNERSHIP', 'VERIFIED', 'ACTIVE')
                RETURNING id
                """)
                .param("txRef", ref + "-tx")
                .query(Long.class)
                .single();
        long transactionRevisionId = jdbcClient.sql("""
                INSERT INTO transaction_revision
                    (transaction_id, revision_no, source_code, source_item_key,
                     source_occurrence, property_type, property_interest, trade_type,
                     bjd_code, identity_status, area_m2, price_manwon, contract_date,
                     source_status, known_at)
                VALUES (:transactionId, 1, 'MOLIT_APT_TRADE', :txRef, 1,
                        'APARTMENT', 'COMPLETED_OWNERSHIP', 'SALE', '1168010100',
                        'VERIFIED', 84, 100000, '2026-05-01', 'ACTIVE', now())
                RETURNING id
                """)
                .param("transactionId", transactionId)
                .param("txRef", ref + "-tx")
                .query(Long.class)
                .single();
        long batchId = jdbcClient.sql("""
                INSERT INTO margin_evaluation_batch
                    (formula_version, config_version, validation_policy_version,
                     calculation_date, status, expected_announcement_count,
                     completed_announcement_count)
                VALUES ('formula-test', 'config-test', 'validation-test',
                        '2026-07-22', 'COMPLETED', 1, 1)
                RETURNING id
                """)
                .query(Long.class)
                .single();
        long evaluationId = jdbcClient.sql("""
                INSERT INTO margin_evaluation_announcement
                    (evaluation_batch_id, announcement_id,
                     expected_primary_unit_count, completed_primary_unit_count, status)
                VALUES (:batchId, :announcementId, 1, 1, 'COMPLETED')
                RETURNING id
                """)
                .param("batchId", batchId)
                .param("announcementId", announcementId)
                .query(Long.class)
                .single();
        long subjectId = jdbcClient.sql("""
                INSERT INTO margin_evaluation_subject
                    (evaluation_announcement_id, announcement_id,
                     announcement_unit_id, announcement_unit_revision_id)
                VALUES (:evaluationId, :announcementId, :unitId, :unitRevisionId)
                RETURNING id
                """)
                .param("evaluationId", evaluationId)
                .param("announcementId", announcementId)
                .param("unitId", unitId)
                .param("unitRevisionId", unitRevisionId)
                .query(Long.class)
                .single();
        long snapshotId = jdbcClient.sql("""
                INSERT INTO margin_evaluation_snapshot
                    (evaluation_subject_id, announcement_id, announcement_unit_id,
                     evaluation_role, valuation_basis, model_version,
                     validation_policy_version, candidate_policy_id, evidence_basis,
                     basis_months, captured_model_status, price_verdict,
                     unavailable_reason, point_estimate_manwon,
                     comparison_cost_high_manwon, price_range_coverage,
                     supply_cost_coverage,
                     transaction_count, distinct_complex_count)
                VALUES (:subjectId, :announcementId, :unitId, 'PRIMARY',
                        'CURRENT_COMPLETED_OWNERSHIP', 'model-test', 'validation-test',
                        'CO_A06', 'SAME_COMPLEX', 6, 'SHADOW', 'UNAVAILABLE',
                        'MODEL_UNCALIBRATED', 100000, 70000, 'TOP_ONLY',
                        'BASE_SUPPLY_ONLY', 1, 1)
                RETURNING id
                """)
                .param("subjectId", subjectId)
                .param("announcementId", announcementId)
                .param("unitId", unitId)
                .query(Long.class)
                .single();
        jdbcClient.sql("""
                INSERT INTO margin_evaluation_comparable
                    (evaluation_snapshot_id, transaction_revision_id, included,
                     inclusion_or_exclusion_reason, model_input_price,
                     time_adjusted_price, candidate_value, property_interest, rank)
                VALUES (:snapshotId, :transactionRevisionId, true, 'INCLUDED',
                        100000, 100000, 100000, 'COMPLETED_OWNERSHIP', 1)
                """)
                .param("snapshotId", snapshotId)
                .param("transactionRevisionId", transactionRevisionId)
                .update();
        long publicationId = jdbcClient.sql("""
                INSERT INTO margin_evaluation_publication
                    (announcement_id, publication_scope, evaluation_announcement_id)
                VALUES (:announcementId, 'SHADOW', :evaluationId)
                RETURNING id
                """)
                .param("announcementId", announcementId)
                .param("evaluationId", evaluationId)
                .query(Long.class)
                .single();
        jdbcClient.sql("""
                INSERT INTO margin_evaluation_publication_current
                    (announcement_id, publication_scope, publication_id)
                VALUES (:announcementId, 'SHADOW', :publicationId)
                """)
                .param("announcementId", announcementId)
                .param("publicationId", publicationId)
                .update();

        ShadowMarginQueryService service = new ShadowMarginQueryService(
                new JdbcShadowMarginQueryStore(jdbcClient));

        assertThat(service.publications(20))
                .singleElement()
                .satisfies(publication -> {
                    assertThat(publication.publicationId()).isEqualTo(publicationId);
                    assertThat(publication.snapshotCount()).isEqualTo(1);
                    assertThat(publication.unavailableCount()).isEqualTo(1);
                });
        assertThat(service.detail(publicationId).snapshots())
                .singleElement()
                .satisfies(snapshot -> {
                    assertThat(snapshot.snapshotId()).isEqualTo(snapshotId);
                    assertThat(snapshot.candidatePolicyId()).isEqualTo("CO_A06");
                    assertThat(snapshot.pointEstimateManwon()).isEqualByComparingTo("100000");
                    assertThat(snapshot.supplyAmountManwon()).isEqualTo(70000L);
                });
        assertThat(service.comparables(snapshotId, true, 200))
                .singleElement()
                .satisfies(comparable -> {
                    assertThat(comparable.transactionRevisionId()).isEqualTo(transactionRevisionId);
                    assertThat(comparable.reason()).isEqualTo("INCLUDED");
                    assertThat(comparable.rawPriceManwon()).isEqualTo(100000L);
                });

        var privateView = new PrivateMarginViewService(service, true).current(announcementId);
        assertThat(privateView).isNotNull();
        assertThat(privateView.publicationId()).isEqualTo(publicationId);
        assertThat(privateView.units())
                .singleElement()
                .satisfies(unit -> {
                    assertThat(unit.valuationBasis())
                            .isEqualTo("CURRENT_COMPLETED_OWNERSHIP");
                    assertThat(unit.supplyAmountManwon()).isEqualTo(70000L);
                    assertThat(unit.simplePriceDifferenceManwon())
                            .isEqualByComparingTo("30000");
                    assertThat(unit.simplePriceDifferenceRatio())
                            .isEqualByComparingTo("0.30000000");
                });
        assertThat(new PrivateMarginViewService(service, false).current(announcementId))
                .isNull();
    }
}
