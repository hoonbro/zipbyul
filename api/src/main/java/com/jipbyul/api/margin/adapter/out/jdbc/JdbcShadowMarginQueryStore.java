package com.jipbyul.api.margin.adapter.out.jdbc;

import com.jipbyul.api.margin.application.port.out.ShadowMarginQueryStore;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcShadowMarginQueryStore implements ShadowMarginQueryStore {

    private static final String PUBLICATION_SELECT = """
            SELECT publication.id AS publication_id, publication.announcement_id,
                   announcement.title AS announcement_title,
                   publication.publication_scope, publication.published_at,
                   batch.calculation_date, batch.calculated_at,
                   batch.formula_version, batch.config_version,
                   evaluation.status, evaluation.expected_primary_unit_count,
                   evaluation.completed_primary_unit_count,
                   count(snapshot.id)::integer AS snapshot_count,
                   count(snapshot.id) FILTER (
                       WHERE snapshot.price_verdict='UNAVAILABLE'
                   )::integer AS unavailable_count
            FROM margin_evaluation_publication publication
            JOIN margin_evaluation_announcement evaluation
              ON evaluation.id=publication.evaluation_announcement_id
            JOIN margin_evaluation_batch batch ON batch.id=evaluation.evaluation_batch_id
            JOIN housing_announcements announcement ON announcement.id=publication.announcement_id
            LEFT JOIN margin_evaluation_subject subject
              ON subject.evaluation_announcement_id=evaluation.id
            LEFT JOIN margin_evaluation_snapshot snapshot
              ON snapshot.evaluation_subject_id=subject.id
            """;

    private final JdbcClient jdbcClient;

    public JdbcShadowMarginQueryStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public List<ShadowMarginPublication> publications(int limit) {
        return jdbcClient.sql(PUBLICATION_SELECT + """
                JOIN margin_evaluation_publication_current current
                  ON current.publication_id=publication.id
                 AND current.announcement_id=publication.announcement_id
                 AND current.publication_scope=publication.publication_scope
                WHERE publication.publication_scope='SHADOW'
                GROUP BY publication.id, announcement.title, batch.id, evaluation.id
                ORDER BY publication.published_at DESC, publication.id DESC
                LIMIT :limit
                """)
                .param("limit", limit)
                .query(JdbcShadowMarginQueryStore::mapPublication)
                .list();
    }

    @Override
    public Optional<ShadowMarginPublication> publication(long publicationId) {
        return jdbcClient.sql(PUBLICATION_SELECT + """
                WHERE publication.id=:publicationId
                  AND publication.publication_scope='SHADOW'
                GROUP BY publication.id, announcement.title, batch.id, evaluation.id
                """)
                .param("publicationId", publicationId)
                .query(JdbcShadowMarginQueryStore::mapPublication)
                .optional();
    }

    @Override
    public Optional<ShadowMarginPublication> currentPublication(long announcementId) {
        return jdbcClient.sql(PUBLICATION_SELECT + """
                JOIN margin_evaluation_publication_current current
                  ON current.publication_id=publication.id
                 AND current.announcement_id=publication.announcement_id
                 AND current.publication_scope=publication.publication_scope
                WHERE publication.announcement_id=:announcementId
                  AND publication.publication_scope='SHADOW'
                  AND announcement.is_displayable=true
                GROUP BY publication.id, announcement.title, batch.id, evaluation.id
                """)
                .param("announcementId", announcementId)
                .query(JdbcShadowMarginQueryStore::mapPublication)
                .optional();
    }

    @Override
    public List<ShadowMarginSnapshot> snapshots(long publicationId) {
        return jdbcClient.sql("""
                SELECT snapshot.id AS snapshot_id, snapshot.announcement_unit_id,
                       unit.house_type, unit.exclusive_area_m2,
                       snapshot.comparison_cost_high_manwon AS supply_amount_manwon,
                       snapshot.evaluation_role, snapshot.valuation_basis,
                       snapshot.candidate_policy_id, snapshot.evidence_basis,
                       snapshot.captured_model_status, snapshot.price_verdict,
                       snapshot.unavailable_reason, snapshot.point_estimate_manwon,
                       snapshot.evidence_p25_manwon, snapshot.evidence_p75_manwon,
                       snapshot.transaction_count, snapshot.distinct_complex_count,
                       snapshot.market_as_of_date, snapshot.evidence_cutoff_date,
                       snapshot.comparable_end_date, snapshot.index_code,
                       snapshot.index_reference_month
                FROM margin_evaluation_publication publication
                JOIN margin_evaluation_announcement evaluation
                  ON evaluation.id=publication.evaluation_announcement_id
                JOIN margin_evaluation_subject subject
                  ON subject.evaluation_announcement_id=evaluation.id
                JOIN announcement_unit_revision unit
                  ON unit.id=subject.announcement_unit_revision_id
                JOIN margin_evaluation_snapshot snapshot
                  ON snapshot.evaluation_subject_id=subject.id
                WHERE publication.id=:publicationId
                  AND publication.publication_scope='SHADOW'
                ORDER BY snapshot.evaluation_role, unit.exclusive_area_m2, snapshot.id
                """)
                .param("publicationId", publicationId)
                .query(JdbcShadowMarginQueryStore::mapSnapshot)
                .list();
    }

    @Override
    public boolean shadowSnapshotExists(long snapshotId) {
        return jdbcClient.sql("""
                SELECT EXISTS (
                    SELECT 1
                    FROM margin_evaluation_snapshot snapshot
                    JOIN margin_evaluation_subject subject
                      ON subject.id=snapshot.evaluation_subject_id
                    JOIN margin_evaluation_publication publication
                      ON publication.evaluation_announcement_id=subject.evaluation_announcement_id
                    WHERE snapshot.id=:snapshotId
                      AND publication.publication_scope='SHADOW'
                )
                """)
                .param("snapshotId", snapshotId)
                .query(Boolean.class)
                .single();
    }

    @Override
    public List<ShadowMarginComparable> comparables(long snapshotId, Boolean included, int limit) {
        String inclusionFilter = included == null ? "" : " AND comparable.included=:included\n";
        JdbcClient.StatementSpec statement = jdbcClient.sql("""
                SELECT comparable.id AS comparable_id,
                       comparable.transaction_revision_id, comparable.included,
                       comparable.inclusion_or_exclusion_reason,
                       comparable.model_input_price, comparable.time_adjusted_price,
                       comparable.candidate_value, comparable.complex_id,
                       comparable.property_interest, comparable.distance_m, comparable.rank,
                       transaction.contract_date, transaction.area_m2,
                       transaction.price_manwon AS raw_price_manwon,
                       transaction.dealing_type
                FROM margin_evaluation_comparable comparable
                JOIN transaction_revision transaction
                  ON transaction.id=comparable.transaction_revision_id
                WHERE comparable.evaluation_snapshot_id=:snapshotId
                """ + inclusionFilter + """
                ORDER BY comparable.included DESC, comparable.rank NULLS LAST, comparable.id
                LIMIT :limit
                """)
                .param("snapshotId", snapshotId)
                .param("limit", limit);
        if (included != null) {
            statement = statement.param("included", included);
        }
        return statement.query(JdbcShadowMarginQueryStore::mapComparable).list();
    }

    private static ShadowMarginPublication mapPublication(ResultSet rs, int rowNum) throws SQLException {
        return new ShadowMarginPublication(
                rs.getLong("publication_id"),
                rs.getLong("announcement_id"),
                rs.getString("announcement_title"),
                rs.getString("publication_scope"),
                rs.getObject("published_at", OffsetDateTime.class),
                rs.getObject("calculation_date", LocalDate.class),
                rs.getObject("calculated_at", OffsetDateTime.class),
                rs.getString("formula_version"),
                rs.getString("config_version"),
                rs.getString("status"),
                rs.getInt("expected_primary_unit_count"),
                rs.getInt("completed_primary_unit_count"),
                rs.getInt("snapshot_count"),
                rs.getInt("unavailable_count"));
    }

    private static ShadowMarginSnapshot mapSnapshot(ResultSet rs, int rowNum) throws SQLException {
        return new ShadowMarginSnapshot(
                rs.getLong("snapshot_id"),
                rs.getLong("announcement_unit_id"),
                rs.getString("house_type"),
                rs.getBigDecimal("exclusive_area_m2"),
                rs.getString("evaluation_role"),
                rs.getString("valuation_basis"),
                rs.getString("candidate_policy_id"),
                rs.getString("evidence_basis"),
                rs.getString("captured_model_status"),
                rs.getString("price_verdict"),
                rs.getString("unavailable_reason"),
                rs.getBigDecimal("point_estimate_manwon"),
                rs.getBigDecimal("evidence_p25_manwon"),
                rs.getBigDecimal("evidence_p75_manwon"),
                nullableLong(rs.getBigDecimal("supply_amount_manwon")),
                rs.getInt("transaction_count"),
                rs.getInt("distinct_complex_count"),
                rs.getObject("market_as_of_date", LocalDate.class),
                rs.getObject("evidence_cutoff_date", LocalDate.class),
                rs.getObject("comparable_end_date", LocalDate.class),
                rs.getString("index_code"),
                rs.getString("index_reference_month"));
    }

    private static Long nullableLong(BigDecimal value) {
        return value == null ? null : value.longValueExact();
    }

    private static ShadowMarginComparable mapComparable(ResultSet rs, int rowNum) throws SQLException {
        return new ShadowMarginComparable(
                rs.getLong("comparable_id"),
                rs.getLong("transaction_revision_id"),
                rs.getBoolean("included"),
                rs.getString("inclusion_or_exclusion_reason"),
                rs.getBigDecimal("model_input_price"),
                rs.getBigDecimal("time_adjusted_price"),
                rs.getBigDecimal("candidate_value"),
                rs.getObject("complex_id", UUID.class),
                rs.getString("property_interest"),
                rs.getBigDecimal("distance_m"),
                (Integer) rs.getObject("rank"),
                rs.getObject("contract_date", LocalDate.class),
                rs.getBigDecimal("area_m2"),
                (Long) rs.getObject("raw_price_manwon"),
                rs.getString("dealing_type"));
    }
}
