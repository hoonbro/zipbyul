package com.jipbyul.api.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

class SecurityConfigurationTest {

    @Test
    void actuatorHealthNeverExposesComponentDetails() throws IOException {
        Object value = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .get(0)
                .getProperty("management.endpoint.health.show-details");

        assertThat(value).isEqualTo("never");
    }
}
