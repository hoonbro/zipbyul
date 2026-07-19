package com.jipbyul.api.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.admin.adapter.out.jdbc.JdbcCollectionJobStore;
import com.jipbyul.api.admin.application.service.CollectionJobService;
import com.jipbyul.api.announcement.application.api.AnnouncementSchedule;
import com.jipbyul.api.source.SourceHealthController;
import com.jipbyul.api.source.adapter.out.jdbc.JdbcSourceQueryStore;
import com.jipbyul.api.source.application.service.SourceQueryService;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CollectionResultPostgresTest extends PostgresIntegrationTestSupport {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        jdbcClient.sql("DELETE FROM collection_job WHERE source='v32-test'").update();
        jdbcClient.sql("DELETE FROM collect_job_log WHERE source_code='ECOS'").update();
        jdbcClient.sql("DELETE FROM source_health_status WHERE source_code='ECOS'").update();
    }

    @Test
    void partialResultAndFailureScopeAreReturnedAsStructuredJson() {
        jdbcClient.sql("""
                INSERT INTO collection_job (source, status, result_json)
                VALUES ('v32-test', 'PARTIAL',
                        '{"attempted_count":2,"succeeded_count":1,"failed_count":1}'::jsonb)
                """).update();
        jdbcClient.sql("""
                INSERT INTO collect_job_log
                    (source_code, status, fetched_count, new_count, duplicate_count,
                     attempted_count, succeeded_count, failed_count, excluded_count,
                     failure_reasons, started_at)
                VALUES ('ECOS', 'PARTIAL', 12, 1, 11, 2, 1, 1, 0,
                        '[{"adapter":"ECOS","endpoint":"BASE_RATE","region":"서울",
                           "period":"202601-202612","error_code":"HTTP_TIMEOUT"}]'::jsonb,
                        now())
                """).update();
        jdbcClient.sql("""
                INSERT INTO source_health_status
                    (source_code, last_status, last_partial_at, last_failure_scope)
                VALUES ('ECOS', 'PARTIAL', now(),
                        '[{"adapter":"ECOS","endpoint":"BASE_RATE",
                           "error_code":"HTTP_TIMEOUT"}]'::jsonb)
                """).update();

        CollectionJobController jobs = new CollectionJobController(
                new CollectionJobService(new JdbcCollectionJobStore(jdbcClient)), objectMapper);
        var job = jobs.jobs(10).stream().filter(item -> item.source().equals("v32-test")).findFirst().orElseThrow();
        var log = jobs.logs(10).stream().filter(item -> item.sourceCode().equals("ECOS")).findFirst().orElseThrow();
        var health = new SourceHealthController(
                new SourceQueryService(new JdbcSourceQueryStore(jdbcClient)), objectMapper).list().stream()
                .filter(item -> item.sourceCode().equals("ECOS"))
                .findFirst()
                .orElseThrow();

        assertThat(job.status()).isEqualTo("PARTIAL");
        assertThat(job.resultJson().get("failed_count").asInt()).isEqualTo(1);
        assertThat(log.attemptedCount()).isEqualTo(2);
        assertThat(log.failureReasons().get(0).get("error_code").asText()).isEqualTo("HTTP_TIMEOUT");
        assertThat(health.lastStatus()).isEqualTo("PARTIAL");
        assertThat(health.lastPartialAt()).isNotNull();
        assertThat(health.lastFailureScope().get(0).get("endpoint").asText()).isEqualTo("BASE_RATE");
        assertThat(health.partialRuns24h()).isEqualTo(1);
    }

    @Test
    void announcementScheduleSerializesWithSeparateScheduleType() throws Exception {
        String json = objectMapper.writeValueAsString(
                new AnnouncementSchedule("APPLICATION", null, null, "청약 접수"));

        assertThat(json).contains("\"scheduleType\":\"APPLICATION\"");
        assertThat(json).doesNotContain("eventType");
    }
}
