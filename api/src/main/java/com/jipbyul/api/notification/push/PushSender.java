package com.jipbyul.api.notification.push;

import java.util.Map;

public interface PushSender {

    /** 이 구현이 담당하는 채널. user_devices.kind 와 매칭한다. */
    String channel();

    /**
     * 단일 기기로 푸시 발송. 채널 가용 여부와 무관하게 결과를 반환한다.
     * data 는 클라이언트 딥링크용 페이로드(예: link=/announcements/12). 비어있을 수 있다.
     */
    PushResult send(PushTarget target, String title, String body, Map<String, String> data);

    boolean isEnabled();
}
