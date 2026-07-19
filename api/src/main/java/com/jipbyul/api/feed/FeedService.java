package com.jipbyul.api.feed;

import com.jipbyul.api.common.Times;
import com.jipbyul.api.feed.application.api.FeedEventCandidate;
import com.jipbyul.api.feed.application.api.FeedFreshness;
import com.jipbyul.api.feed.application.port.out.FeedQueryStore;
import com.jipbyul.api.feed.dto.FeedHomeResponse;
import com.jipbyul.api.feed.dto.FeedHomeResponse.DataFreshness;
import com.jipbyul.api.feed.dto.FeedHomeResponse.UrgentEvent;
import com.jipbyul.api.feed.dto.FeedHomeResponse.UserCard;
import com.jipbyul.api.margin.application.api.AnnouncementMargin;
import com.jipbyul.api.margin.application.api.SafetyMarginQuery;
import com.jipbyul.api.margin.application.api.UnitMargin;
import com.jipbyul.api.marketindex.application.api.MarketOutlookCard;
import com.jipbyul.api.marketindex.application.api.MarketOutlookQuery;
import com.jipbyul.api.transaction.application.api.TransactionQuery;
import com.jipbyul.api.user.application.api.ActiveUserGuard;
import com.jipbyul.api.user.domain.InterestMatching;
import com.jipbyul.api.watch.application.api.WatchQuery;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class FeedService {

    private static final int URGENT_WINDOW_DAYS = 7;
    private static final int URGENT_LIMIT = 5;
    private static final int RECENT_TX_LIMIT = 5;

    private final FeedQueryStore queryStore;
    private final ActiveUserGuard anonymousUserService;
    private final WatchQuery watchService;
    private final MarketOutlookQuery marketIndexService;
    private final TransactionQuery transactionService;
    private final SafetyMarginQuery marginService;

    public FeedService(
            FeedQueryStore queryStore,
            ActiveUserGuard anonymousUserService,
            WatchQuery watchService,
            MarketOutlookQuery marketIndexService,
            TransactionQuery transactionService,
            SafetyMarginQuery marginService) {
        this.queryStore = queryStore;
        this.anonymousUserService = anonymousUserService;
        this.watchService = watchService;
        this.marketIndexService = marketIndexService;
        this.transactionService = transactionService;
        this.marginService = marginService;
    }

    public FeedHomeResponse home(UUID anonymousId) {
        anonymousUserService.requireActive(anonymousId);

        List<String> watchRegions = watchService.watchRegions(anonymousId);
        List<String> interestTypes = queryStore.interestTypes(anonymousId);
        LocalDate today = Times.today();

        return new FeedHomeResponse(
                today,
                new UserCard(anonymousId, watchRegions, interestTypes),
                marketOutlook(),
                urgentEvents(today, watchRegions, interestTypes),
                watchService.summary(watchRegions),
                transactionService.recentByRegions(watchRegions, RECENT_TX_LIMIT),
                dataFreshness());
    }

    private MarketOutlookCard marketOutlook() {
        try {
            return marketIndexService.housePriceOutlookCard();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private List<UrgentEvent> urgentEvents(LocalDate today, List<String> watchRegions, List<String> interestTypes) {
        List<FeedEventCandidate> candidates =
                queryStore.urgentCandidates(today, today.plusDays(URGENT_WINDOW_DAYS));

        boolean hasPrefs = !watchRegions.isEmpty() || !interestTypes.isEmpty();
        List<FeedEventCandidate> matched = new ArrayList<>();
        List<Integer> starsList = new ArrayList<>();
        List<Integer> baseList = new ArrayList<>();
        for (FeedEventCandidate c : candidates) {
            long dDay = ChronoUnit.DAYS.between(today, c.eventDate());
            boolean regionMatch = c.guName() != null && watchRegions.contains(c.guName());
            boolean typeMatch = InterestMatching.matches(interestTypes, c.supplyType());
            if (hasPrefs && !regionMatch && !typeMatch) {
                continue; // 관심 없는 이벤트는 홈 피드에서 제외
            }
            int base = deadlineBaseScore(dDay);
            int delta = (regionMatch ? 2 : 0) + (typeMatch ? 2 : 0);
            matched.add(c);
            baseList.add(base);
            starsList.add(stars(clamp(base + delta, 0, 10)));
        }

        record Scored(FeedEventCandidate c, int base, int stars, long dDay) {}
        List<Scored> scored = new ArrayList<>();
        for (int i = 0; i < matched.size(); i++) {
            FeedEventCandidate c = matched.get(i);
            scored.add(new Scored(c, baseList.get(i), starsList.get(i),
                    ChronoUnit.DAYS.between(today, c.eventDate())));
        }
        scored.sort(Comparator
                .comparingInt(Scored::stars).reversed()
                .thenComparingLong(Scored::dDay));
        if (scored.size() > URGENT_LIMIT) {
            scored = scored.subList(0, URGENT_LIMIT);
        }

        // W1 히어로 칩 — 상위 카드에 한해 안전마진(매매형)·임대보증금(임대형) 일괄 조회
        List<Long> refIds = scored.stream().map(s -> s.c().refId()).distinct().toList();
        Map<Long, AnnouncementMargin> margins = marginService.compute(refIds);
        Map<Long, Long> deposits = queryStore.minimumDeposits(refIds);

        return scored.stream().map(s -> {
            FeedEventCandidate c = s.c();
            AnnouncementMargin m = margins.get(c.refId());
            UnitMargin best = m == null ? null : m.units().stream()
                    .filter(u -> u.marginManwon() != null)
                    .max(Comparator.comparingLong(UnitMargin::marginManwon))
                    .orElse(null);
            return new UrgentEvent(c.id(), c.refId(), c.eventType(), c.title(), c.guName(),
                    c.eventDate(), s.dDay(), s.base(), s.stars(), c.sourceName(),
                    c.supplyType(),
                    choosePriceCap(m, c.priceCap()),
                    m != null ? m.representativeGrade() : null,
                    best != null ? best.houseType() : null,
                    best != null ? best.marginManwon() : null,
                    deposits.get(c.refId()),
                    c.winnerAnnounceDate());
        }).toList();
    }

    private DataFreshness dataFreshness() {
        FeedFreshness freshness = queryStore.freshness();

        List<String> notices = new ArrayList<>();
        notices.add("실거래가는 신고 지연으로 최근 데이터가 일부 누락될 수 있습니다.");
        if (freshness.anyUnavailable()) {
            notices.add("일부 데이터는 마지막 갱신 기준입니다.");
        }
        return new DataFreshness(
                freshness.lastSuccess(), freshness.anyUnavailable(), notices);
    }

    private int deadlineBaseScore(long dDay) {
        if (dDay <= 1) {
            return 3;
        }
        if (dDay <= 3) {
            return 2;
        }
        return 1;
    }

    private int stars(int finalScore) {
        if (finalScore <= 1) {
            return 1;
        }
        if (finalScore <= 3) {
            return 2;
        }
        if (finalScore <= 5) {
            return 3;
        }
        if (finalScore <= 7) {
            return 4;
        }
        return 5;
    }

    private int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    static Boolean choosePriceCap(AnnouncementMargin margin, Boolean fallback) {
        return margin != null ? Boolean.valueOf(margin.priceCap()) : fallback;
    }

}
