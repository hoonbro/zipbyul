package com.jipbyul.api.notification;

import com.jipbyul.api.common.Times;
import com.jipbyul.api.margin.SafetyMarginService;
import com.jipbyul.api.margin.dto.AnnouncementMargin;
import com.jipbyul.api.notification.push.PushOutcome;
import com.jipbyul.api.notification.push.PushResult;
import com.jipbyul.api.notification.push.PushSender;
import com.jipbyul.api.notification.push.PushTarget;
import com.jipbyul.api.user.InterestMatching;
import com.jipbyul.api.user.InterestType;
import java.sql.Array;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** outbox 소비 + fan-out + 사용자별 점수/판정 + dedup + 발송(기획안 6장·7장). */
@Service
public class NotificationDispatcher {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

    enum Outcome { IMMEDIATE, DIGEST, IGNORE }

    private final JdbcClient jdbcClient;
    private final OutboxClaimer claimer;
    private final Map<String, PushSender> pushSenders;
    private final SafetyMarginService marginService;

    public NotificationDispatcher(
            JdbcClient jdbcClient,
            OutboxClaimer claimer,
            List<PushSender> pushSenders,
            SafetyMarginService marginService) {
        this.jdbcClient = jdbcClient;
        this.claimer = claimer;
        this.pushSenders = pushSenders.stream()
                .collect(Collectors.toMap(PushSender::channel, s -> s));
        this.marginService = marginService;
    }

    /** 한 사이클: 미처리 이벤트 클레임 후 각각 fan-out. 반환 = 처리한 이벤트 수. */
    public int runOnce() {
        List<OutboxEvent> events = claimer.claim();
        for (OutboxEvent event : events) {
            try {
                fanOut(event);
                if (!claimer.markDone(event)) {
                    log.warn("이벤트 완료 fencing 실패 id={}", event.id());
                }
            } catch (RuntimeException e) {
                log.error("이벤트 처리 실패 id={}", event.id(), e);
                String errorCode = "FANOUT_" + e.getClass().getSimpleName().toUpperCase();
                if (!claimer.markRetry(event, errorCode)) {
                    log.warn("이벤트 재시도 fencing 실패 id={}", event.id());
                }
            }
        }
        return events.size();
    }

    private void fanOut(OutboxEvent event) {
        FanoutPlan plan = planFanout(event);
        for (FanoutTarget target : plan.targets()) {
            Candidate user = target.user();
            if (target.outcome() == Outcome.IMMEDIATE) {
                if (target.deferred()) {
                    enqueue(event, plan.context(), user, plan.today(), target.finalScore(), "PUSH",
                            target.availableAt());
                } else {
                    deliver(event, plan.context(), user, plan.today(), target.finalScore());
                }
            } else if (target.outcome() == Outcome.DIGEST && user.dailyDigestEnabled()) {
                enqueue(event, plan.context(), user, plan.today(), target.finalScore(), "DIGEST",
                        target.availableAt());
            }
        }
    }

    FanoutPlan planFanout(OutboxEvent event) {
        LocalDate today = Times.today();
        if (!isDeliverable(event)) {
            return new FanoutPlan(new EventContext("", "", null, null, null), today, List.of());
        }
        EventContext ctx = enrich(event);
        OffsetDateTime now = OffsetDateTime.now(Times.KST);
        List<FanoutTarget> targets = new java.util.ArrayList<>();

        for (Candidate user : candidates(event.guName(), eventInterestCode(event, ctx), ctx.complexNorm())) {
            boolean regionMatch = event.guName() != null && user.watchGus().contains(event.guName());
            boolean complexMatch = "TRANSACTION_NEW".equals(event.eventType())
                    && event.guName() != null
                    && ctx.complexNorm() != null
                    && user.txAlertComplexKeys().contains(complexKey(event.guName(), ctx.complexNorm()));
            boolean exactBjdMatch = "TRANSACTION_NEW".equals(event.eventType())
                    && ctx.bjdCode() != null
                    && user.watchBjdCodes().contains(ctx.bjdCode());
            boolean typeMatch = typeMatch(event, ctx, user);
            if (!regionMatch && !complexMatch && !typeMatch) {
                continue;
            }
            int delta = (regionMatch ? 2 : 0) + (complexMatch ? 4 : 0) + (typeMatch ? 2 : 0);
            int finalScore = clamp(event.baseScore() + delta, 0, 10);
            Outcome outcome = decide(event.eventType(), user.alertLevel(), user.txAlertOptin(),
                    regionMatch, complexMatch || exactBjdMatch,
                    "ANNOUNCEMENT".equals(event.refType()), finalScore);
            if (outcome == Outcome.IMMEDIATE) {
                boolean deferred = inDnd(now.toLocalTime(), user.dndStart(), user.dndEnd());
                targets.add(new FanoutTarget(user, finalScore, outcome,
                        deferred ? nextAllowedAt(now, user.dndStart(), user.dndEnd()) : now,
                        deferred));
            } else if (outcome == Outcome.DIGEST) {
                targets.add(new FanoutTarget(user, finalScore, outcome,
                        nextDigestAt(now, user.dailyDigestTime(), user.dndStart(), user.dndEnd()), true));
            }
        }
        return new FanoutPlan(ctx, today, targets);
    }

    /** DND 종료/하루요약 시각이 지난 예약 알림을 전달한다. 반환 = 클레임한 로그 수. */
    public int dispatchDue() {
        jdbcClient.sql("""
                UPDATE notification_logs
                SET status='PENDING', claimed_at=NULL
                WHERE status='CLAIMED' AND claimed_at < now() - interval '5 minutes'
                """).update();

        jdbcClient.sql("""
                UPDATE notification_logs nl
                SET status='SKIPPED'
                FROM domain_event de
                WHERE nl.domain_event_id=de.id
                  AND nl.status='PENDING'
                  AND (de.status='CANCELLED' OR de.cancelled_at IS NOT NULL)
                """).update();

        jdbcClient.sql("""
                UPDATE notification_logs nl
                SET status='SKIPPED'
                FROM domain_event de
                JOIN real_estate_transactions t
                  ON de.ref_type='TRANSACTION' AND de.ref_id=t.id
                WHERE nl.domain_event_id=de.id
                  AND nl.status='PENDING'
                  AND de.event_type='TRANSACTION_NEW'
                  AND t.cancelled=true
                """).update();

        List<PendingDelivery> due = jdbcClient.sql("""
                SELECT nl.id, nl.anonymous_id, nl.domain_event_id, nl.channel, nl.final_score,
                       de.event_type, de.ref_type, de.ref_id, de.gu_name, de.base_score
                FROM notification_logs nl
                JOIN domain_event de ON de.id = nl.domain_event_id
                JOIN anonymous_users au ON au.anonymous_id = nl.anonymous_id AND au.status = 'ACTIVE'
                WHERE nl.status = 'PENDING' AND nl.available_at <= now()
                ORDER BY nl.available_at, nl.id
                LIMIT 100
                """)
                .query((rs, n) -> new PendingDelivery(
                        rs.getLong("id"),
                        rs.getObject("anonymous_id", UUID.class),
                        new OutboxEvent(
                                rs.getLong("domain_event_id"), rs.getString("event_type"),
                                rs.getString("ref_type"), rs.getLong("ref_id"),
                                rs.getString("gu_name"), rs.getInt("base_score")),
                        rs.getString("channel"), rs.getInt("final_score")))
                .list();

        List<PendingDelivery> claimed = due.stream().filter(this::claim).toList();
        claimed.stream()
                .filter(d -> !"DIGEST".equals(d.channel()))
                .forEach(d -> deliverClaimed(List.of(d), false));

        Map<UUID, List<PendingDelivery>> digestGroups = claimed.stream()
                .filter(d -> "DIGEST".equals(d.channel()))
                .collect(Collectors.groupingBy(PendingDelivery::anonymousId));
        digestGroups.values().forEach(group -> deliverClaimed(group, true));
        return claimed.size();
    }

    private boolean isDeliverable(OutboxEvent event) {
        if (!"TRANSACTION_NEW".equals(event.eventType())) {
            return true;
        }
        return Boolean.TRUE.equals(jdbcClient.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM real_estate_transactions
                    WHERE id=:id AND cancelled=false
                )
                """)
                .param("id", event.refId())
                .query(Boolean.class)
                .single());
    }

    static Outcome decide(String eventType, String alertLevel, boolean txAlertOptin,
                          boolean regionMatch, boolean transactionNarrowMatch,
                          boolean locationBound, int finalScore) {
        if ("TRANSACTION_NEW".equals(eventType)) {
            return (txAlertOptin && transactionNarrowMatch && finalScore >= 4)
                    ? Outcome.IMMEDIATE : Outcome.DIGEST;
        }
        if (locationBound && !regionMatch) {
            return "REGION_ONLY".equals(alertLevel) ? Outcome.IGNORE : Outcome.DIGEST;
        }
        return switch (alertLevel) {
            case "ALL" -> Outcome.IMMEDIATE;
            case "IMPORTANT_ONLY" -> finalScore >= 4 ? Outcome.IMMEDIATE : Outcome.DIGEST;
            case "DEADLINE_ONLY" ->
                    "APPLICATION_DEADLINE".equals(eventType) ? Outcome.IMMEDIATE : Outcome.DIGEST;
            case "REGION_ONLY" -> !regionMatch ? Outcome.IGNORE
                    : (finalScore >= 4 ? Outcome.IMMEDIATE : Outcome.DIGEST);
            case "DAILY_DIGEST_ONLY" -> Outcome.DIGEST;
            default -> Outcome.DIGEST;
        };
    }

    private void deliver(OutboxEvent event, EventContext ctx, Candidate user, LocalDate today, int finalScore) {
        String dedupKey = dedupKey(user.anonymousId(), event, today);
        List<Device> tokens = devices(user.anonymousId());
        String channel = tokens.isEmpty() ? "IN_APP" : "PUSH";

        Long logId = jdbcClient.sql("""
                INSERT INTO notification_logs
                    (anonymous_id, domain_event_id, channel, status, dedup_key, final_score, sent_at, title, body)
                VALUES (:uid, :eid, :channel, 'SENT', :dedup, :score, now(), :title, :body)
                ON CONFLICT (anonymous_id, dedup_key) DO NOTHING
                RETURNING id
                """)
                .param("uid", user.anonymousId())
                .param("eid", event.id())
                .param("channel", channel)
                .param("dedup", dedupKey)
                .param("score", finalScore)
                .param("title", ctx.title())
                .param("body", ctx.body())
                .query(Long.class)
                .optional()
                .orElse(null);

        if (logId == null) {
            return; // 이미 발송(DEDUPED)
        }
        if (tokens.isEmpty()) {
            return; // IN_APP 알림함 기록만 (status SENT)
        }

        PushAttempt attempt = send(tokens, ctx.title(), ctx.body(), deeplink(event));
        if (!attempt.anySuccess()) {
            jdbcClient.sql("UPDATE notification_logs SET status='FAILED' WHERE id=:id")
                    .param("id", logId).update();
            log.warn("푸시 실패 user={} event={} reason={}",
                    user.anonymousId(), event.id(), attempt.lastReason());
        }
    }

    private void enqueue(OutboxEvent event, EventContext ctx, Candidate user, LocalDate today,
                         int finalScore, String channel, OffsetDateTime availableAt) {
        jdbcClient.sql("""
                INSERT INTO notification_logs
                    (anonymous_id, domain_event_id, channel, status, dedup_key, final_score, available_at, title, body)
                VALUES (:uid, :eid, :channel, 'PENDING', :dedup, :score, :availableAt, :title, :body)
                ON CONFLICT (anonymous_id, dedup_key) DO NOTHING
                """)
                .param("uid", user.anonymousId())
                .param("eid", event.id())
                .param("channel", channel)
                .param("dedup", dedupKey(user.anonymousId(), event, today))
                .param("score", finalScore)
                .param("availableAt", availableAt)
                .param("title", ctx.title())
                .param("body", ctx.body())
                .update();
    }

    private boolean claim(PendingDelivery delivery) {
        return jdbcClient.sql("""
                UPDATE notification_logs SET status='CLAIMED', claimed_at=now()
                WHERE id=:id AND status='PENDING'
                """)
                .param("id", delivery.logId())
                .update() == 1;
    }

    private void deliverClaimed(List<PendingDelivery> deliveries, boolean digest) {
        if (deliveries.isEmpty()) {
            return;
        }
        PendingDelivery first = deliveries.get(0);
        try {
            List<Device> tokens = devices(first.anonymousId());
            if (tokens.isEmpty()) {
                markDelivery(deliveries, "SENT", true);
                return;
            }

            EventContext firstContext = enrich(first.event());
            String title = digest ? "집별 하루 요약" : firstContext.title();
            String body = digest ? digestBody(deliveries) : firstContext.body();
            Map<String, String> data = digest ? Map.of("link", "/") : deeplink(first.event());
            PushAttempt attempt = send(tokens, title, body, data);
            markDelivery(deliveries, attempt.anySuccess() ? "SENT" : "FAILED", false);
            if (!attempt.anySuccess()) {
                log.warn("예약 푸시 실패 user={} count={} reason={}",
                        first.anonymousId(), deliveries.size(), attempt.lastReason());
            }
        } catch (RuntimeException e) {
            markDelivery(deliveries, "FAILED", false);
            log.error("예약 알림 처리 실패 user={} count={}", first.anonymousId(), deliveries.size(), e);
        }
    }

    /** K1 하루 요약 — 「새 공고 2 · 마감 임박 1 · 새 실거래 19」 카테고리 집계. */
    private String digestBody(List<PendingDelivery> deliveries) {
        long newAnn = deliveries.stream().filter(d -> "ANNOUNCEMENT_NEW".equals(d.event().eventType())).count();
        long deadline = deliveries.stream().filter(d -> "APPLICATION_DEADLINE".equals(d.event().eventType())).count();
        long newTx = deliveries.stream().filter(d -> "TRANSACTION_NEW".equals(d.event().eventType())).count();
        long etc = deliveries.size() - newAnn - deadline - newTx;
        List<String> parts = new java.util.ArrayList<>();
        if (newAnn > 0) {
            parts.add("새 공고 " + newAnn);
        }
        if (deadline > 0) {
            parts.add("마감 임박 " + deadline);
        }
        if (newTx > 0) {
            parts.add("새 실거래 " + newTx);
        }
        if (etc > 0) {
            parts.add("기타 " + etc);
        }
        return parts.isEmpty()
                ? deliveries.size() + "개의 새 소식이 있습니다."
                : String.join(" · ", parts) + " — 관심 조건 기준";
    }

    /** 잠금화면 알림 탭은 홈으로 연다. ref 메타데이터는 후속 화면/분석용으로 유지한다. */
    Map<String, String> deeplink(OutboxEvent event) {
        return Map.of("link", "/", "refType", event.refType(), "refId", String.valueOf(event.refId()));
    }

    private PushAttempt send(List<Device> devices, String title, String body, Map<String, String> data) {
        boolean anySuccess = false;
        String lastReason = null;
        for (Device device : devices) {
            PushSender sender = pushSenders.get(device.kind());
            PushResult result = sender == null
                    ? PushResult.configuration("NO_SENDER_" + device.kind())
                    : sender.send(device.target(), title, body, data);
            if (result.outcome() == PushOutcome.SUCCESS) {
                anySuccess = true;
                jdbcClient.sql("UPDATE user_devices SET last_success_at=now(), failure_count=0 WHERE id=:id")
                        .param("id", device.id()).update();
            } else if (result.outcome() == PushOutcome.PERMANENT_DEVICE) {
                lastReason = result.failureCode();
                jdbcClient.sql("""
                        UPDATE user_devices
                        SET last_failure_at=now(), failure_count=failure_count+1, push_enabled=false
                        WHERE id=:id
                        """).param("id", device.id()).update();
            } else {
                lastReason = result.failureCode();
                if (result.outcome() == PushOutcome.CONFIGURATION) {
                    log.error("푸시 설정 오류 provider={} code={}", device.kind(), result.failureCode());
                }
            }
        }
        return new PushAttempt(anySuccess, lastReason);
    }

    private void markDelivery(List<PendingDelivery> deliveries, String status, boolean inApp) {
        for (PendingDelivery delivery : deliveries) {
            jdbcClient.sql("""
                    UPDATE notification_logs
                    SET status=:status, channel=CASE WHEN :inApp THEN 'IN_APP' ELSE channel END,
                        sent_at=now(), available_at=NULL, claimed_at=NULL
                    WHERE id=:id AND status='CLAIMED'
                    """)
                    .param("status", status)
                    .param("inApp", inApp)
                    .param("id", delivery.logId())
                    .update();
        }
    }

    private String dedupKey(UUID anonymousId, OutboxEvent event, LocalDate date) {
        return anonymousId + "|" + event.eventType() + "|" + event.refType()
                + "|" + event.refId() + "|" + date;
    }

    private boolean typeMatch(OutboxEvent event, EventContext ctx, Candidate user) {
        Set<String> interests = user.interestTypes();
        return switch (event.eventType()) {
            case "TRANSACTION_NEW" -> interests.contains("TRANSACTION");
            case "RATE_DECISION" -> interests.contains("POLICY_RATE");
            case "MARKET_INDEX_UPDATED" -> interests.contains("HOUSE_PRICE_OUTLOOK");
            default -> InterestMatching.matches(interests, ctx.supplyType());
        };
    }

    /** 이벤트가 매칭되는 관심유형 코드(SQL 선필터용). 매핑 없으면 null. */
    private String eventInterestCode(OutboxEvent event, EventContext ctx) {
        return switch (event.eventType()) {
            case "TRANSACTION_NEW" -> "TRANSACTION";
            case "RATE_DECISION" -> "POLICY_RATE";
            case "MARKET_INDEX_UPDATED" -> "HOUSE_PRICE_OUTLOOK";
            default -> {
                InterestType mapped = InterestMatching.forSupplyType(ctx.supplyType());
                yield mapped == null ? null : mapped.name();
            }
        };
    }

    private List<Candidate> candidates(String guName, String interestCode, String complexNorm) {
        return jdbcClient.sql("""
                SELECT up.anonymous_id, up.alert_level, up.interest_types, up.tx_alert_optin,
                       up.daily_digest_enabled, up.daily_digest_time, up.dnd_start, up.dnd_end
                FROM user_preferences up
                JOIN anonymous_users au ON au.anonymous_id = up.anonymous_id AND au.status = 'ACTIVE'
                WHERE (:gu::varchar IS NOT NULL
                       AND EXISTS (SELECT 1 FROM user_watch_regions w
                                   WHERE w.anonymous_id = up.anonymous_id AND w.gu_name = :gu::varchar))
                   OR (:interest::varchar IS NOT NULL
                       AND :interest::varchar = ANY(up.interest_types))
                   OR (:complexNorm::varchar IS NOT NULL AND :gu::varchar IS NOT NULL
                       AND EXISTS (SELECT 1 FROM user_watch_complexes c
                                   WHERE c.anonymous_id = up.anonymous_id
                                     AND c.gu_name = :gu::varchar
                                     AND c.complex_norm = :complexNorm::varchar
                                     AND c.tx_alert_enabled = true))
                """)
                .param("gu", guName)
                .param("interest", interestCode)
                .param("complexNorm", complexNorm)
                .query((rs, n) -> {
                    UUID id = rs.getObject("anonymous_id", UUID.class);
                    Array arr = rs.getArray("interest_types");
                    Set<String> interests = arr == null ? Set.of()
                            : Arrays.stream((String[]) arr.getArray()).collect(Collectors.toSet());
                    return new Candidate(id, rs.getString("alert_level"), interests,
                            rs.getBoolean("tx_alert_optin"), watchGus(id), watchBjdCodes(id),
                            txAlertComplexKeys(id),
                            rs.getBoolean("daily_digest_enabled"),
                            rs.getObject("daily_digest_time", LocalTime.class),
                            rs.getObject("dnd_start", LocalTime.class),
                            rs.getObject("dnd_end", LocalTime.class));
                })
                .list();
    }

    private Set<String> watchGus(UUID anonymousId) {
        return jdbcClient.sql("SELECT DISTINCT gu_name FROM user_watch_regions WHERE anonymous_id=:id")
                .param("id", anonymousId).query(String.class).set();
    }

    private Set<String> watchBjdCodes(UUID anonymousId) {
        return jdbcClient.sql("""
                SELECT DISTINCT btrim(bjd_code)
                FROM user_watch_regions
                WHERE anonymous_id=:id AND bjd_code IS NOT NULL
                """)
                .param("id", anonymousId).query(String.class).set();
    }

    private Set<String> txAlertComplexKeys(UUID anonymousId) {
        return jdbcClient.sql("""
                SELECT gu_name || '|' || complex_norm
                FROM user_watch_complexes
                WHERE anonymous_id=:id AND tx_alert_enabled=true
                """)
                .param("id", anonymousId).query(String.class).set();
    }

    private static String complexKey(String guName, String complexNorm) {
        return guName + "|" + complexNorm;
    }

    List<Device> devices(UUID anonymousId) {
        return jdbcClient.sql("""
                SELECT id, kind, device_token, endpoint, p256dh, auth
                FROM user_devices WHERE anonymous_id=:id AND push_enabled=true
                """)
                .param("id", anonymousId)
                .query((rs, n) -> new Device(rs.getLong("id"), rs.getString("kind"),
                        rs.getString("device_token"), rs.getString("endpoint"),
                        rs.getString("p256dh"), rs.getString("auth")))
                .list();
    }

    private static final Map<String, String> MARGIN_LABELS =
            Map.of("HIGH", "높음", "MID", "보통", "LOW", "낮음");

    /** K1 잠금화면 푸시 — D-day·지역·안전마진(공고), 면적·가격·직전대비(실거래), 금리값·결정(정책). */
    private EventContext enrich(OutboxEvent event) {
        LocalDate today = Times.today();
        if ("ANNOUNCEMENT".equals(event.refType())) {
            Ann ann = jdbcClient.sql(
                    "SELECT title, supply_type, gu_name, apply_end FROM housing_announcements WHERE id=:id")
                    .param("id", event.refId())
                    .query((rs, n) -> new Ann(rs.getString("title"), rs.getString("supply_type"),
                            rs.getString("gu_name"), rs.getObject("apply_end", LocalDate.class)))
                    .optional().orElse(new Ann("공고", null, null, null));
            Long dDay = ann.applyEnd() != null
                    ? java.time.temporal.ChronoUnit.DAYS.between(today, ann.applyEnd()) : null;
            String title = switch (event.eventType()) {
                case "ANNOUNCEMENT_NEW" -> "새 청약·공공임대 공고";
                case "APPLICATION_START" -> "접수 시작";
                case "APPLICATION_DEADLINE" -> dDay != null && dDay >= 0
                        ? "접수 마감 " + (dDay == 0 ? "오늘" : "D-" + dDay)
                        : "접수 마감 임박";
                case "WINNER_ANNOUNCEMENT" -> "당첨자 발표";
                case "CONTRACT" -> "계약";
                default -> "공고 소식";
            };
            String marginLabel = null;
            try {
                AnnouncementMargin m = marginService.compute(List.of(event.refId())).get(event.refId());
                marginLabel = m != null ? MARGIN_LABELS.get(m.representativeGrade()) : null;
            } catch (RuntimeException e) {
                log.warn("푸시 마진 조회 실패 announcement={}", event.refId(), e);
            }
            String suffix = java.util.stream.Stream.of(
                    ann.guName(),
                    marginLabel != null ? "안전마진 " + marginLabel : null)
                    .filter(java.util.Objects::nonNull)
                    .collect(Collectors.joining(" · "));
            String body = suffix.isEmpty() ? ann.title() : ann.title() + " — " + suffix;
            return new EventContext(title, body, ann.supplyType(), null, null);
        }
        if ("TRANSACTION_NEW".equals(event.eventType())) {
            Tx tx = jdbcClient.sql("""
                    SELECT t.gu_name, t.dong_name, t.complex_name, t.trade_type, t.area_m2,
                           t.price_manwon, t.monthly_rent_manwon,
                           btrim(t.bjd_code) AS bjd_code,
                           regexp_replace(t.complex_name, '[[:space:]()0-9차]', '', 'g') AS complex_norm,
                           prev.price_manwon AS prev_price
                    FROM real_estate_transactions t
                    LEFT JOIN LATERAL (
                        SELECT p.price_manwon
                        FROM real_estate_transactions p
                        WHERE t.complex_name IS NOT NULL AND t.price_manwon IS NOT NULL
                          AND p.cancelled = false
                          AND p.gu_name = t.gu_name AND p.complex_name = t.complex_name
                          AND p.trade_type = t.trade_type AND p.price_manwon IS NOT NULL
                          AND (t.area_m2 IS NULL OR p.area_m2 BETWEEN t.area_m2 - 5 AND t.area_m2 + 5)
                          AND (p.contract_date < t.contract_date
                               OR (p.contract_date = t.contract_date AND p.id < t.id))
                        ORDER BY p.contract_date DESC, p.id DESC LIMIT 1
                    ) prev ON true
                    WHERE t.id = :id AND t.cancelled = false
                    """)
                    .param("id", event.refId())
                    .query((rs, n) -> new Tx(
                            rs.getString("gu_name"), rs.getString("dong_name"),
                            rs.getString("complex_name"), rs.getString("trade_type"),
                            rs.getBigDecimal("area_m2"), (Long) rs.getObject("price_manwon"),
                            (Long) rs.getObject("monthly_rent_manwon"),
                            rs.getString("bjd_code"), rs.getString("complex_norm"),
                            (Long) rs.getObject("prev_price")))
                    .optional().orElse(null);
            if (tx == null) {
                return new EventContext("실거래 신규 등록", "새 실거래가 등록됐습니다.", null, null, null);
            }
            String tradeLabel = switch (tx.tradeType() == null ? "" : tx.tradeType()) {
                case "SALE" -> "매매";
                case "JEONSE" -> "전세";
                case "MONTHLY" -> "월세";
                case "PRESALE" -> "분양권";
                default -> "";
            };
            StringBuilder body = new StringBuilder();
            if (tx.areaM2() != null) {
                body.append(Math.round(tx.areaM2().doubleValue())).append("㎡ ");
            }
            body.append(tradeLabel);
            if (tx.priceManwon() != null) {
                body.append(' ').append(priceText(tx.priceManwon()));
                if (tx.monthlyRent() != null) {
                    body.append('/').append(String.format("%,d만", tx.monthlyRent()));
                }
            }
            body.append(" 등록");
            if (tx.priceManwon() != null && tx.prevPrice() != null) {
                long diff = tx.priceManwon() - tx.prevPrice();
                body.append(" — 직전 대비 ").append(diff == 0 ? "보합"
                        : (diff > 0 ? "+" : "-") + priceText(Math.abs(diff)));
            }
            String title = tx.complexName() != null
                    ? String.join(" ",
                            java.util.stream.Stream.of(tx.guName(), tx.dongName(), tx.complexName())
                                    .filter(java.util.Objects::nonNull).toList())
                    : "실거래 신규 등록";
            return new EventContext(title, body.toString().trim(), null, tx.complexNorm(), tx.bjdCode());
        }
        if ("RATE_DECISION".equals(event.eventType())) {
            List<Double> rates = jdbcClient.sql("""
                    SELECT value FROM market_index_snapshots
                    WHERE index_code = 'BASE_RATE' ORDER BY base_month DESC LIMIT 2
                    """)
                    .query(Double.class).list();
            if (rates.isEmpty()) {
                return new EventContext("기준금리 결정", "기준금리 변경 소식이 있습니다.", null, null, null);
            }
            String decision = rates.size() < 2 ? ""
                    : rates.get(0) > rates.get(1) ? " 인상"
                    : rates.get(0) < rates.get(1) ? " 인하" : " 동결";
            LocalDate next = jdbcClient.sql("""
                    SELECT min(event_date) FROM calendar_items
                    WHERE event_type = 'RATE_DECISION' AND event_date > :today
                    """)
                    .param("today", today)
                    .query(LocalDate.class).optional().orElse(null);
            String body = "기준금리 " + stripTrailingZero(rates.get(0)) + "%" + decision
                    + (next != null
                            ? " — 다음 결정 " + next.getMonthValue() + "/" + next.getDayOfMonth() + " 캘린더에서 확인"
                            : "");
            return new EventContext("기준금리 결정", body, null, null, null);
        }
        if ("MARKET_INDEX_UPDATED".equals(event.eventType())) {
            return new EventContext("집값 전망 심리 갱신", "이번 달 전망 심리가 갱신됐습니다.", null, null, null);
        }
        return new EventContext(event.eventType(), "", null, null, null);
    }

    /** 만원 → 「18.2억」/「6,800만」 */
    private static String priceText(long manwon) {
        if (manwon >= 10000) {
            double eok = manwon / 10000.0;
            return (eok == Math.floor(eok) ? String.valueOf((long) eok)
                    : String.format("%.1f", eok)) + "억";
        }
        return String.format("%,d만", manwon);
    }

    private static String stripTrailingZero(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    private int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    static boolean inDnd(LocalTime time, LocalTime start, LocalTime end) {
        if (start == null || end == null || start.equals(end)) {
            return false;
        }
        if (start.isBefore(end)) {
            return !time.isBefore(start) && time.isBefore(end);
        }
        return !time.isBefore(start) || time.isBefore(end);
    }

    static OffsetDateTime nextAllowedAt(OffsetDateTime now, LocalTime start, LocalTime end) {
        if (!inDnd(now.toLocalTime(), start, end)) {
            return now;
        }
        LocalDate endDate = now.toLocalDate();
        if (start.isAfter(end) && !now.toLocalTime().isBefore(start)) {
            endDate = endDate.plusDays(1);
        }
        return endDate.atTime(end).atZone(Times.KST).toOffsetDateTime();
    }

    static OffsetDateTime nextDigestAt(OffsetDateTime now, LocalTime digestTime,
                                       LocalTime dndStart, LocalTime dndEnd) {
        LocalTime effectiveTime = digestTime == null ? LocalTime.of(8, 0) : digestTime;
        OffsetDateTime scheduled = now.toLocalDate().atTime(effectiveTime)
                .atZone(Times.KST).toOffsetDateTime();
        if (!scheduled.isAfter(now)) {
            scheduled = scheduled.plusDays(1);
        }
        return nextAllowedAt(scheduled, dndStart, dndEnd);
    }

    record Candidate(UUID anonymousId, String alertLevel, Set<String> interestTypes,
                     boolean txAlertOptin, Set<String> watchGus, Set<String> watchBjdCodes,
                     Set<String> txAlertComplexKeys,
                     boolean dailyDigestEnabled, LocalTime dailyDigestTime,
                     LocalTime dndStart, LocalTime dndEnd) {}

    record Device(long id, String kind, String token, String endpoint, String p256dh, String auth) {
        PushTarget target() {
            return "WEBPUSH".equals(kind)
                    ? PushTarget.webpush(endpoint, p256dh, auth)
                    : PushTarget.fcm(token);
        }
    }

    private record PendingDelivery(long logId, UUID anonymousId, OutboxEvent event,
                                   String channel, int finalScore) {}

    private record PushAttempt(boolean anySuccess, String lastReason) {}

    private record Tx(String guName, String dongName, String complexName, String tradeType,
                      java.math.BigDecimal areaM2, Long priceManwon, Long monthlyRent,
                      String bjdCode, String complexNorm, Long prevPrice) {}

    record EventContext(String title, String body, String supplyType, String complexNorm,
                        String bjdCode) {}

    record FanoutTarget(Candidate user, int finalScore, Outcome outcome,
                        OffsetDateTime availableAt, boolean deferred) {}

    record FanoutPlan(EventContext context, LocalDate today, List<FanoutTarget> targets) {}

    private record Ann(String title, String supplyType, String guName, LocalDate applyEnd) {}
}
