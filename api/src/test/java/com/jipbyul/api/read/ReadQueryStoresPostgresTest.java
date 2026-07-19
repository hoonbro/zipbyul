package com.jipbyul.api.read;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.announcement.adapter.out.jdbc.JdbcAnnouncementQueryStore;
import com.jipbyul.api.announcement.application.api.AnnouncementQuery;
import com.jipbyul.api.feed.adapter.out.jdbc.JdbcFeedQueryStore;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReadQueryStoresPostgresTest extends PostgresIntegrationTestSupport {

    private static final String ANNOUNCEMENT_KEY = "read-query-store-test";
    private static final String UNIT_KEY = "read-query-store-unit-test";

    private UUID anonymousId;
    private long announcementId;

    @BeforeEach
    void setUp() {
        anonymousId = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO anonymous_users(anonymous_id) VALUES (:id)")
                .param("id", anonymousId)
                .update();
        jdbcClient.sql("""
                INSERT INTO user_preferences(anonymous_id, interest_types)
                VALUES (:id, ARRAY['HAPPY_HOUSE']::varchar[])
                """)
                .param("id", anonymousId)
                .update();
        announcementId = jdbcClient.sql("""
                INSERT INTO housing_announcements
                    (source_code, source_ref_id, pblanc_no, title, supply_type,
                     gu_name, apply_start, apply_end, source_url, summary_json,
                     dedup_hash, presentation_type, target_groups, published_date,
                     notice_status, is_displayable)
                VALUES
                    ('APPLYHOME_APT', :key, 'P-READ-1', '조회 경계 테스트 공고',
                     'HAPPY_HOUSE', '강남구', current_date, current_date + 3,
                     'https://example.com/read', '{"지역":"서울 강남구"}'::jsonb,
                     :key, 'COMPLEX_RENTAL', ARRAY['YOUTH']::varchar[], current_date,
                     'OPEN', true)
                RETURNING id
                """)
                .param("key", ANNOUNCEMENT_KEY)
                .query(Long.class)
                .single();
        jdbcClient.sql("""
                INSERT INTO announcement_unit
                    (announcement_id, house_type, area_m2, supply_count,
                     supply_amount_manwon, dedup_hash)
                VALUES (:id, '59A', 59.0, 10, 32000, :key)
                """)
                .param("id", announcementId)
                .param("key", UNIT_KEY)
                .update();
        jdbcClient.sql("""
                INSERT INTO calendar_items(ref_type, ref_id, event_type, gu_name, event_date)
                VALUES ('ANNOUNCEMENT', :id, 'APPLICATION_DEADLINE', '강남구', current_date + 3)
                """)
                .param("id", announcementId)
                .update();
        jdbcClient.sql("""
                INSERT INTO source_health_status
                    (source_code, last_success_at, display_available)
                VALUES ('ECOS', now(), false)
                ON CONFLICT (source_code) DO UPDATE
                    SET last_success_at=excluded.last_success_at,
                        display_available=excluded.display_available
                """)
                .update();
    }

    @AfterEach
    void tearDown() {
        jdbcClient.sql("DELETE FROM calendar_items WHERE ref_id=:id AND ref_type='ANNOUNCEMENT'")
                .param("id", announcementId)
                .update();
        jdbcClient.sql("DELETE FROM announcement_unit WHERE dedup_hash=:key")
                .param("key", UNIT_KEY)
                .update();
        jdbcClient.sql("DELETE FROM housing_announcements WHERE dedup_hash=:key")
                .param("key", ANNOUNCEMENT_KEY)
                .update();
        jdbcClient.sql("DELETE FROM user_preferences WHERE anonymous_id=:id")
                .param("id", anonymousId)
                .update();
        jdbcClient.sql("DELETE FROM anonymous_users WHERE anonymous_id=:id")
                .param("id", anonymousId)
                .update();
    }

    @Test
    void announcementStoreAppliesFiltersAndLoadsDetail() {
        JdbcAnnouncementQueryStore store = new JdbcAnnouncementQueryStore(
                jdbcClient, new ObjectMapper().findAndRegisterModules());
        AnnouncementQuery query = new AnnouncementQuery(
                List.of("강남구"),
                null,
                null,
                List.of("HAPPY_HOUSE"),
                null,
                "COMPLEX_RENTAL",
                null,
                List.of("YOUTH"),
                10L,
                10L,
                AnnouncementQuery.Status.OPEN,
                7,
                LocalDate.now());

        assertThat(store.count(query)).isEqualTo(1);
        assertThat(store.find(query, 20, 0)).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(announcementId);
            assertThat(item.regionName()).isEqualTo("강남구");
            assertThat(item.targetGroups()).containsExactly("YOUTH");
            assertThat(item.totalSupplyCount()).isEqualTo(10L);
        });
        assertThat(store.detail(announcementId)).get().satisfies(detail -> {
            assertThat(detail.title()).isEqualTo("조회 경계 테스트 공고");
            assertThat(detail.summary()).containsEntry("지역", "서울 강남구");
            assertThat(detail.sites()).isEmpty();
        });
        assertThat(store.regionExists("강남구")).isTrue();
    }

    @Test
    void feedStoreLoadsAllFeedReadModels() {
        JdbcFeedQueryStore store = new JdbcFeedQueryStore(jdbcClient);

        assertThat(store.interestTypes(anonymousId)).containsExactly("HAPPY_HOUSE");
        assertThat(store.urgentCandidates(LocalDate.now(), LocalDate.now().plusDays(7)))
                .anySatisfy(candidate -> {
                    assertThat(candidate.refId()).isEqualTo(announcementId);
                    assertThat(candidate.eventType()).isEqualTo("APPLICATION_DEADLINE");
                });
        assertThat(store.minimumDeposits(List.of(announcementId)))
                .containsEntry(announcementId, 32_000L);
        assertThat(store.freshness().anyUnavailable()).isTrue();
    }
}
