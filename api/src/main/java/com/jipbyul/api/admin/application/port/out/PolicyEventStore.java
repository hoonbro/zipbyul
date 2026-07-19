package com.jipbyul.api.admin.application.port.out;

import com.jipbyul.api.admin.application.api.PolicyEventCommand;
import com.jipbyul.api.admin.application.api.PolicyEventView;
import java.util.List;

public interface PolicyEventStore {
    PolicyEventView save(PolicyEventCommand command);
    List<PolicyEventView> list(int limit);
}
