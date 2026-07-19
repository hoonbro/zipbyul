package com.jipbyul.api.admin;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.jipbyul.api.admin.application.port.out.PolicyEventStore;
import com.jipbyul.api.admin.application.service.PolicyEventService;
import com.jipbyul.api.common.ApiException;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class PolicyEventAdminControllerSecurityTest {

    private final PolicyEventAdminController controller =
            new PolicyEventAdminController(new PolicyEventService(mock(PolicyEventStore.class)));

    @Test
    void rejectsExecutableOrCredentialBearingSourceUrlsBeforeDatabaseWrite() {
        for (String sourceUrl : new String[] {
                "javascript:alert(1)",
                "http://example.com/policy",
                "https://user:password@example.com/policy"
        }) {
            PolicyEventAdminController.PolicyCommand command =
                    new PolicyEventAdminController.PolicyCommand(
                            "정책", LocalDate.of(2026, 7, 14), sourceUrl, true);

            assertThatThrownBy(() -> controller.create(command))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("https URL");
        }
    }
}
