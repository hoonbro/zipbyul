package com.jipbyul.api.source;

import com.jipbyul.api.source.dto.SourceStatusItem;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 사용자 노출용 소스 상태(경량) — 홈 푸터 소스 스트립·수집 지연 배너(X1/X2). */
@RestController
@RequestMapping("/v1/source-status")
public class SourceStatusController {

    private final JdbcClient jdbcClient;

    public SourceStatusController(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @GetMapping
    public List<SourceStatusItem> list() {
        return jdbcClient.sql("""
                SELECT sr.source_code, sr.name, sr.grade,
                       sh.last_success_at,
                       COALESCE(sh.display_available, true) AS display_available
                FROM source_registry sr
                LEFT JOIN source_health_status sh ON sh.source_code = sr.source_code
                ORDER BY sr.grade, sr.source_code
                """)
                .query((rs, n) -> new SourceStatusItem(
                        rs.getString("source_code"),
                        rs.getString("name"),
                        rs.getString("grade"),
                        rs.getObject("last_success_at", OffsetDateTime.class),
                        rs.getBoolean("display_available")))
                .list();
    }
}
