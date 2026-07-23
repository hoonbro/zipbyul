package com.jipbyul.api.margin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

class MarginPhaseOneFoundationPostgresTest extends PostgresIntegrationTestSupport {

    @Test
    void postgisUsesMeterRadiusAndGeographyIndex() throws Exception {
        UUID complexId = jdbcClient.sql("""
                INSERT INTO housing_complex_canonical
                    (property_type, identity_status, identity_source)
                VALUES ('APARTMENT', 'VERIFIED', 'TEST')
                RETURNING id
                """)
                .query(UUID.class)
                .single();

        jdbcClient.sql("""
                INSERT INTO housing_complex_revision
                    (complex_id, bjd_code, exact_address, latitude, longitude,
                     identity_status, identity_source, known_at)
                VALUES
                    (:complexId, '1168000000', '서울 테스트 주소',
                     37.500000, 127.000000, 'VERIFIED', 'TEST', now())
                """)
                .param("complexId", complexId)
                .update();

        boolean withinTwoKilometers = jdbcClient.sql("""
                SELECT ST_DWithin(
                    location::geography,
                    ST_SetSRID(ST_MakePoint(127.010000, 37.500000), 4326)::geography,
                    2000
                )
                FROM housing_complex_revision
                WHERE complex_id=:complexId
                """)
                .param("complexId", complexId)
                .query(Boolean.class)
                .single();
        assertThat(withinTwoKilometers).isTrue();

        List<String> plan = new ArrayList<>();
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute("SET enable_seqscan=off");
            try (ResultSet rows = statement.executeQuery("""
                    EXPLAIN SELECT id
                    FROM housing_complex_revision
                    WHERE location IS NOT NULL
                      AND ST_DWithin(
                        location::geography,
                        ST_SetSRID(ST_MakePoint(127.01, 37.50), 4326)::geography,
                        2000
                      )
                    """)) {
                while (rows.next()) {
                    plan.add(rows.getString(1));
                }
            }
        }
        assertThat(String.join("\n", plan))
                .contains("idx_housing_complex_revision_geography");
    }

    @Test
    void artifactMetadataAndRevisionRowsAreAppendOnly() {
        long artifactId = createPendingArtifact();

        assertThatThrownBy(() -> jdbcClient.sql("""
                UPDATE margin_source_artifact
                SET media_type='text/plain'
                WHERE id=:id
                """)
                .param("id", artifactId)
                .update())
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");

        UUID complexId = jdbcClient.sql("""
                INSERT INTO housing_complex_canonical
                    (property_type, identity_status, identity_source)
                VALUES ('APARTMENT', 'UNVERIFIED', 'TEST')
                RETURNING id
                """)
                .query(UUID.class)
                .single();
        long revisionId = jdbcClient.sql("""
                INSERT INTO housing_complex_revision
                    (complex_id, identity_status, identity_source, known_at,
                     source_artifact_id)
                VALUES (:complexId, 'UNVERIFIED', 'TEST', now(), :artifactId)
                RETURNING id
                """)
                .param("complexId", complexId)
                .param("artifactId", artifactId)
                .query(Long.class)
                .single();

        assertThatThrownBy(() -> jdbcClient.sql("""
                UPDATE housing_complex_revision
                SET identity_status='VERIFIED'
                WHERE id=:id
                """)
                .param("id", revisionId)
                .update())
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    void highRiskArtifactCommandRequiresIndependentApproverAndTypedResult() {
        long artifactId = createPendingArtifact();
        long retentionEventId = jdbcClient.sql("""
                SELECT latest_event_id
                FROM margin_source_artifact_retention_current
                WHERE source_artifact_id=:artifactId
                """)
                .param("artifactId", artifactId)
                .query(Long.class)
                .single();

        long commandId = jdbcClient.sql("""
                INSERT INTO margin_review_command
                    (command_type, target_type, target_source_artifact_id,
                     idempotency_key, requested_by, requested_by_issuer,
                     requested_by_client_id, request_reason)
                VALUES
                    ('ARTIFACT_RETENTION_REVIEW', 'SOURCE_ARTIFACT', :artifactId,
                     :key, 'requester', 'https://issuer.example',
                     'admin-web', 'legal hold')
                RETURNING id
                """)
                .param("artifactId", artifactId)
                .param("key", "phase1-artifact-hold-" + UUID.randomUUID())
                .query(Long.class)
                .single();

        assertThatThrownBy(() -> claim(commandId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("independent approval");

        assertThatThrownBy(() -> jdbcClient.sql("""
                INSERT INTO margin_review_command_approval
                    (command_id, approver, approver_issuer, decision, reason)
                VALUES (:commandId, 'requester', 'https://issuer.example',
                        'APPROVED', 'self approval')
                """)
                .param("commandId", commandId)
                .update())
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("cannot approve own");

        jdbcClient.sql("""
                INSERT INTO margin_review_command_approval
                    (command_id, approver, approver_issuer,
                     approver_client_id, decision, reason)
                VALUES (:commandId, 'second-reviewer', 'https://issuer.example',
                        'admin-web', 'APPROVED', 'four eyes')
                """)
                .param("commandId", commandId)
                .update();
        claim(commandId);

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
        OffsetDateTime expiresAt = now.plusDays(30);
        long holdEventId = jdbcClient.sql("""
                INSERT INTO margin_source_artifact_retention_event
                    (source_artifact_id, action, retention_class,
                     retention_policy_version, retention_expires_at, legal_hold,
                     effective_at, supersedes_event_id, actor, actor_issuer,
                     actor_client_id, review_command_id)
                VALUES
                    (:artifactId, 'HOLD', 'TRANSIENT_TERMS_PENDING',
                     'margin-artifact-v1', :expiresAt, true,
                     :effectiveAt, :supersedesEventId, 'collector',
                     'urn:zipbyul:service', 'collector', :commandId)
                RETURNING id
                """)
                .param("artifactId", artifactId)
                .param("expiresAt", expiresAt)
                .param("effectiveAt", now)
                .param("supersedesEventId", retentionEventId)
                .param("commandId", commandId)
                .query(Long.class)
                .single();

        jdbcClient.sql("""
                UPDATE margin_source_artifact_retention_current
                SET retention_class='TRANSIENT_TERMS_PENDING',
                    retention_policy_version='margin-artifact-v1',
                    retention_expires_at=:expiresAt,
                    legal_hold=true,
                    latest_event_id=:eventId,
                    updated_at=:effectiveAt
                WHERE source_artifact_id=:artifactId
                """)
                .param("expiresAt", expiresAt)
                .param("eventId", holdEventId)
                .param("effectiveAt", now)
                .param("artifactId", artifactId)
                .update();

        jdbcClient.sql("""
                INSERT INTO margin_review_command_result
                    (command_id, artifact_retention_event_id)
                VALUES (:commandId, :eventId)
                """)
                .param("commandId", commandId)
                .param("eventId", holdEventId)
                .update();

        jdbcClient.sql("""
                UPDATE margin_review_command
                SET status='DONE', completed_at=now(), result_json='{}'::jsonb
                WHERE id=:commandId
                """)
                .param("commandId", commandId)
                .update();

        assertThat(jdbcClient.sql("""
                SELECT status FROM margin_review_command WHERE id=:commandId
                """)
                .param("commandId", commandId)
                .query(String.class)
                .single()).isEqualTo("DONE");
        assertThat(jdbcClient.sql("""
                SELECT legal_hold
                FROM margin_source_artifact_retention_current
                WHERE source_artifact_id=:artifactId
                """)
                .param("artifactId", artifactId)
                .query(Boolean.class)
                .single()).isTrue();
    }

    private static void claim(long commandId) {
        jdbcClient.sql("""
                UPDATE margin_review_command
                SET status='RUNNING',
                    claim_token=gen_random_uuid(),
                    claimed_by='collector-test',
                    claimed_at=now(),
                    lease_expires_at=now() + interval '5 minutes',
                    attempt_count=attempt_count + 1
                WHERE id=:commandId
                """)
                .param("commandId", commandId)
                .update();
    }

    private static long createPendingArtifact() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
        long artifactId = jdbcClient.sql("""
                INSERT INTO margin_source_artifact
                    (source_code, source_ref_id, content_hash, byte_size,
                     media_type, captured_at, known_at, storage_key,
                     storage_version_id)
                VALUES
                    ('APPLYHOME_APT', :sourceRef, :contentHash, 128,
                     'application/json', :capturedAt, :knownAt,
                     :storageKey, 'version-1')
                RETURNING id
                """)
                .param("sourceRef", "phase1-artifact-" + UUID.randomUUID())
                .param("contentHash", UUID.randomUUID().toString().replace("-", "")
                        + UUID.randomUUID().toString().replace("-", ""))
                .param("capturedAt", now)
                .param("knownAt", now)
                .param("storageKey", "sha256/" + UUID.randomUUID())
                .query(Long.class)
                .single();

        long termsEventId = jdbcClient.sql("""
                INSERT INTO margin_source_artifact_terms_event
                    (source_artifact_id, previous_status, next_status,
                     terms_reference, decided_at, actor, actor_issuer)
                VALUES
                    (:artifactId, NULL, 'PENDING',
                     'https://www.data.go.kr/data/15098547/openapi.do',
                     :decidedAt, 'collector', 'urn:zipbyul:service')
                RETURNING id
                """)
                .param("artifactId", artifactId)
                .param("decidedAt", now)
                .query(Long.class)
                .single();
        jdbcClient.sql("""
                INSERT INTO margin_source_artifact_terms_current
                    (source_artifact_id, status, terms_reference,
                     latest_event_id, updated_at)
                VALUES
                    (:artifactId, 'PENDING',
                     'https://www.data.go.kr/data/15098547/openapi.do',
                     :eventId, :updatedAt)
                """)
                .param("artifactId", artifactId)
                .param("eventId", termsEventId)
                .param("updatedAt", now)
                .update();

        long verificationEventId = jdbcClient.sql("""
                INSERT INTO margin_source_artifact_verification_event
                    (source_artifact_id, previous_status, next_status,
                     checked_at, actor, actor_issuer)
                VALUES
                    (:artifactId, NULL, 'PENDING', :checkedAt,
                     'collector', 'urn:zipbyul:service')
                RETURNING id
                """)
                .param("artifactId", artifactId)
                .param("checkedAt", now)
                .query(Long.class)
                .single();
        jdbcClient.sql("""
                INSERT INTO margin_source_artifact_verification_current
                    (source_artifact_id, status, latest_event_id, updated_at)
                VALUES (:artifactId, 'PENDING', :eventId, :updatedAt)
                """)
                .param("artifactId", artifactId)
                .param("eventId", verificationEventId)
                .param("updatedAt", now)
                .update();

        OffsetDateTime expiresAt = now.plusDays(30);
        long retentionEventId = jdbcClient.sql("""
                INSERT INTO margin_source_artifact_retention_event
                    (source_artifact_id, action, retention_class,
                     retention_policy_version, retention_expires_at,
                     legal_hold, effective_at, actor, actor_issuer)
                VALUES
                    (:artifactId, 'CLASSIFY', 'TRANSIENT_TERMS_PENDING',
                     'margin-artifact-v1', :expiresAt, false, :effectiveAt,
                     'collector', 'urn:zipbyul:service')
                RETURNING id
                """)
                .param("artifactId", artifactId)
                .param("expiresAt", expiresAt)
                .param("effectiveAt", now)
                .query(Long.class)
                .single();
        jdbcClient.sql("""
                INSERT INTO margin_source_artifact_retention_current
                    (source_artifact_id, retention_class,
                     retention_policy_version, retention_expires_at,
                     legal_hold, latest_event_id, updated_at)
                VALUES
                    (:artifactId, 'TRANSIENT_TERMS_PENDING',
                     'margin-artifact-v1', :expiresAt, false,
                     :eventId, :updatedAt)
                """)
                .param("artifactId", artifactId)
                .param("expiresAt", expiresAt)
                .param("eventId", retentionEventId)
                .param("updatedAt", now)
                .update();
        return artifactId;
    }
}
