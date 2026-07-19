package com.jipbyul.api.user;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.user.application.api.ActiveUserGuard;
import com.jipbyul.api.user.dto.AnonymousUserResponse;
import com.jipbyul.api.user.dto.DataPreview;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AnonymousUserService implements ActiveUserGuard {

    private final JdbcClient jdbcClient;

    public AnonymousUserService(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** 최초 접속 시 익명 식별자 발급 + 기본 설정 행 생성. */
    @Transactional
    public AnonymousUserResponse create() {
        UUID id = UUID.randomUUID();
        AnonymousUserResponse user = jdbcClient.sql("""
                INSERT INTO anonymous_users (anonymous_id)
                VALUES (:id)
                RETURNING anonymous_id, status, created_at
                """)
                .param("id", id)
                .query(AnonymousUserResponse.class)
                .single();
        jdbcClient.sql("INSERT INTO user_preferences (anonymous_id) VALUES (:id)")
                .param("id", id)
                .update();
        jdbcClient.sql("""
                INSERT INTO notification_digest_cursor (anonymous_id, last_fanout_seq)
                SELECT :id, last_value FROM notification_fanout_sequence WHERE singleton_id=1
                """).param("id", id).update();
        return user;
    }

    /** 식별자가 존재하고 ACTIVE인지 확인하고 last_seen_at을 갱신한다. 아니면 NOT_FOUND. */
    @Transactional
    @Override
    public void requireActive(UUID anonymousId) {
        String status = jdbcClient.sql("SELECT status FROM anonymous_users WHERE anonymous_id = :id")
                .param("id", anonymousId)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new ApiException(ErrorCode.ANONYMOUS_USER_NOT_FOUND));
        if (!"ACTIVE".equals(status)) {
            throw new ApiException(ErrorCode.ANONYMOUS_USER_NOT_FOUND);
        }
        jdbcClient.sql("UPDATE anonymous_users SET last_seen_at = now() WHERE anonymous_id = :id")
                .param("id", anonymousId)
                .update();
    }

    /** 삭제 프리뷰: DELETE /v1/me/data 실행 시 제거될 데이터 카운트(D1/D2 다이얼로그). */
    @Transactional
    public DataPreview previewData(UUID anonymousId) {
        requireActive(anonymousId);
        return jdbcClient.sql("""
                SELECT (SELECT count(*) FROM user_devices WHERE anonymous_id = :id) AS device_count,
                       (SELECT count(*) FROM user_watch_regions WHERE anonymous_id = :id) AS watch_region_count,
                       (SELECT count(*) FROM user_watch_complexes WHERE anonymous_id = :id) AS watch_complex_count,
                       (SELECT COALESCE(cardinality(interest_types), 0)
                          FROM user_preferences WHERE anonymous_id = :id) AS interest_type_count,
                       ((SELECT count(*) FROM notification_logs WHERE anonymous_id = :id)
                        + (SELECT count(*) FROM notification_inbox WHERE anonymous_id = :id)) AS notification_count
                """)
                .param("id", anonymousId)
                .query((rs, n) -> new DataPreview(
                        maskId(anonymousId),
                        rs.getInt("device_count"),
                        rs.getInt("watch_region_count"),
                        rs.getInt("watch_complex_count"),
                        rs.getInt("interest_type_count"),
                        rs.getInt("notification_count")))
                .single();
    }

    private static String maskId(UUID anonymousId) {
        return anonymousId.toString().substring(0, 8) + "…";
    }

    /** 익명 사용자 데이터 삭제: 진행 중 전달 claim을 무효화한 뒤 사용자 소유 데이터를 제거한다. */
    @Transactional
    public void deleteData(UUID anonymousId) {
        requireActive(anonymousId);
        jdbcClient.sql("UPDATE anonymous_users SET status = 'DELETED' WHERE anonymous_id = :id")
                .param("id", anonymousId)
                .update();
        jdbcClient.sql("""
                UPDATE notification_delivery nd
                SET status = 'CANCELLED',
                    claim_token = NULL,
                    claimed_by = NULL,
                    claimed_at = NULL,
                    lease_expires_at = NULL,
                    last_failure_kind = NULL,
                    last_failure_code = 'USER_DELETED',
                    terminal_at = now()
                FROM notification_inbox ni
                WHERE nd.inbox_id = ni.id
                  AND ni.anonymous_id = :id
                  AND nd.status IN ('PENDING', 'CLAIMED', 'RETRY_WAIT')
                """).param("id", anonymousId).update();
        jdbcClient.sql("DELETE FROM notification_inbox WHERE anonymous_id = :id").param("id", anonymousId).update();
        jdbcClient.sql("DELETE FROM notification_digest_run WHERE anonymous_id = :id")
                .param("id", anonymousId).update();
        jdbcClient.sql("DELETE FROM notification_digest_cursor WHERE anonymous_id = :id")
                .param("id", anonymousId).update();
        jdbcClient.sql("DELETE FROM notification_logs WHERE anonymous_id = :id").param("id", anonymousId).update();
        jdbcClient.sql("DELETE FROM user_devices WHERE anonymous_id = :id").param("id", anonymousId).update();
        jdbcClient.sql("DELETE FROM user_watch_regions WHERE anonymous_id = :id").param("id", anonymousId).update();
        jdbcClient.sql("DELETE FROM user_watch_complexes WHERE anonymous_id = :id").param("id", anonymousId).update();
        jdbcClient.sql("DELETE FROM user_preferences WHERE anonymous_id = :id").param("id", anonymousId).update();
    }
}
