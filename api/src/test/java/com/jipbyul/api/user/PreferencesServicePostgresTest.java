package com.jipbyul.api.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.support.PostgresIntegrationTestSupport;
import com.jipbyul.api.user.dto.PreferencesRequest;
import com.jipbyul.api.user.dto.WatchRegionDto;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PreferencesServicePostgresTest extends PostgresIntegrationTestSupport {

    @Test
    void newPreferencesUseDefaultDndAndStoreWatchScopeAtGuLevel() throws Exception {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("INSERT INTO anonymous_users (anonymous_id) VALUES (:id)")
                .param("id", id).update();
        jdbcClient.sql("INSERT INTO user_preferences (anonymous_id) VALUES (:id)")
                .param("id", id).update();
        String guName = jdbcClient.sql("""
                SELECT gu_name FROM region_code WHERE is_active ORDER BY gu_name LIMIT 1
                """).query(String.class).single();
        PreferencesService service = new PreferencesService(jdbcClient, new AnonymousUserService(jdbcClient));

        var response = service.update(id, new PreferencesRequest(
                AlertLevel.IMPORTANT_ONLY,
                List.of(InterestType.PRIVATE_SALE_SUB),
                false,
                true,
                LocalTime.of(8, 0),
                null,
                null,
                List.of(new WatchRegionDto(guName, null))));

        assertThat(response.dndStart()).isEqualTo(LocalTime.of(22, 0));
        assertThat(response.dndEnd()).isEqualTo(LocalTime.of(8, 0));
        assertThat(jdbcClient.sql("""
                SELECT bjd_code FROM user_watch_regions WHERE anonymous_id=:id
                """).param("id", id).query(String.class).optional()).isEmpty();
        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(response.watchRegions().get(0));
        assertThat(json).contains("guName").doesNotContain("bjdCode");
    }
}
