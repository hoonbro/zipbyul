package com.jipbyul.api.user;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.user.application.api.PreferenceCommand;
import com.jipbyul.api.user.application.api.PreferenceView;
import com.jipbyul.api.user.application.port.out.PreferenceStore;
import java.util.UUID;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PreferencesService {
    private final PreferenceStore store;
    private final AnonymousUserService users;

    public PreferencesService(PreferenceStore store, AnonymousUserService users) {
        this.store = store;
        this.users = users;
    }

    @Transactional
    public PreferenceView get(UUID anonymousId) {
        users.requireActive(anonymousId);
        return store.load(anonymousId);
    }

    @Transactional
    public PreferenceView update(UUID anonymousId, PreferenceCommand command) {
        users.requireActive(anonymousId);
        Set<String> activeRegions = store.activeRegions();
        for (String region : command.watchRegions()) {
            if (!activeRegions.contains(region)) {
                throw new ApiException(ErrorCode.INVALID_REGION, "지원하지 않는 자치구입니다: " + region);
            }
        }
        boolean wasDigestEnabled = store.isDigestEnabled(anonymousId);
        store.save(anonymousId, command);
        if (command.dailyDigestEnabled() && !wasDigestEnabled) {
            store.resetDigestCursor(anonymousId);
        }
        return store.load(anonymousId);
    }
}
