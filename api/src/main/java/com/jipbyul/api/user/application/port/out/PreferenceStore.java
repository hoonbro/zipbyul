package com.jipbyul.api.user.application.port.out;

import com.jipbyul.api.user.application.api.PreferenceCommand;
import com.jipbyul.api.user.application.api.PreferenceView;
import java.util.Set;
import java.util.UUID;

public interface PreferenceStore {
    PreferenceView load(UUID anonymousId);
    boolean isDigestEnabled(UUID anonymousId);
    Set<String> activeRegions();
    void save(UUID anonymousId, PreferenceCommand command);
    void resetDigestCursor(UUID anonymousId);
}
