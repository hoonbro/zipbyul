package com.jipbyul.api.user.application.api;

import java.util.UUID;

/** 다른 기능이 익명 사용자 활성 상태를 확인할 때 사용하는 안정된 application API. */
public interface ActiveUserGuard {
    void requireActive(UUID anonymousId);
}
