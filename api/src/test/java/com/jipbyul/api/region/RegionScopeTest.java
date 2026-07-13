package com.jipbyul.api.region;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RegionScopeTest {

    @Test
    void fixedSidoScopeExcludesUnknownRegions() {
        assertThat(RegionScope.SEOUL.condition("ha.gu_name"))
                .doesNotContain("ha.gu_name IS NULL")
                .contains("sido_code = :scopeSido");
    }

    @Test
    void allScopeKeepsEveryRegion() {
        assertThat(RegionScope.ALL.condition("ha.gu_name")).isEmpty();
    }
}
