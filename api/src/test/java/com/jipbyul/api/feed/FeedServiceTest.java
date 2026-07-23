package com.jipbyul.api.feed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.jipbyul.api.common.Times;
import com.jipbyul.api.feed.application.api.FeedEventCandidate;
import com.jipbyul.api.feed.application.api.FeedFreshness;
import com.jipbyul.api.feed.application.port.out.FeedQueryStore;
import com.jipbyul.api.marketindex.application.api.MarketOutlookQuery;
import com.jipbyul.api.transaction.application.api.TransactionQuery;
import com.jipbyul.api.user.application.api.ActiveUserGuard;
import com.jipbyul.api.watch.application.api.WatchQuery;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FeedServiceTest {

    @Test
    void exposesSourcePriceCapAndKeepsLegacyMarginFieldsNull() {
        FeedQueryStore queryStore = mock(FeedQueryStore.class);
        ActiveUserGuard activeUserGuard = mock(ActiveUserGuard.class);
        WatchQuery watchQuery = mock(WatchQuery.class);
        MarketOutlookQuery marketOutlookQuery = mock(MarketOutlookQuery.class);
        TransactionQuery transactionQuery = mock(TransactionQuery.class);
        UUID anonymousId = UUID.randomUUID();
        var today = Times.today();

        when(watchQuery.watchRegions(anonymousId)).thenReturn(List.of());
        when(watchQuery.summary(List.of())).thenReturn(List.of());
        when(queryStore.interestTypes(anonymousId)).thenReturn(List.of());
        when(queryStore.urgentCandidates(any(), any())).thenReturn(List.of(
                new FeedEventCandidate(
                        1L, 10L, "APPLICATION_DEADLINE", "강남구", today.plusDays(1),
                        "테스트 공고", "PUBLIC_SALE", true, null, "청약홈")));
        when(queryStore.minimumDeposits(List.of(10L))).thenReturn(Map.of());
        when(queryStore.freshness()).thenReturn(new FeedFreshness(OffsetDateTime.now(), false));
        when(transactionQuery.recentByRegions(List.of(), 5)).thenReturn(List.of());

        var response = new FeedService(
                queryStore, activeUserGuard, watchQuery, marketOutlookQuery, transactionQuery)
                .home(anonymousId);

        assertThat(response.urgentEvents()).singleElement().satisfies(event -> {
            assertThat(event.priceCap()).isTrue();
            assertThat(event.marginGrade()).isNull();
            assertThat(event.marginHouseType()).isNull();
            assertThat(event.marginManwon()).isNull();
        });
    }
}
