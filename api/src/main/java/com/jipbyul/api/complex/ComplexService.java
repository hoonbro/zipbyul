package com.jipbyul.api.complex;

import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import com.jipbyul.api.common.Times;
import com.jipbyul.api.complex.application.api.ComplexAnnouncementMatch;
import com.jipbyul.api.complex.application.api.ComplexDetail;
import com.jipbyul.api.complex.application.api.ComplexSearchItem;
import com.jipbyul.api.complex.application.api.ComplexSearchResponse;
import com.jipbyul.api.complex.application.port.out.ComplexQueryStore;
import com.jipbyul.api.transaction.application.api.TransactionQuery;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class ComplexService {

    private static final int LIMIT = 20;
    private static final int SUGGEST_LIMIT = 5;
    private static final int TREND_MONTHS = 12;
    private static final int SUMMARY_MONTHS = 6;
    private static final int RECENT_TX_LIMIT = 20;

    private final ComplexQueryStore queryStore;
    private final TransactionQuery transactionService;

    public ComplexService(ComplexQueryStore queryStore, TransactionQuery transactionService) {
        this.queryStore = queryStore;
        this.transactionService = transactionService;
    }

    public ComplexSearchResponse search(String guName, String query) {
        String term = query.trim();
        String normalized = normalize(term);
        List<ComplexSearchItem> items = withActiveAnnouncements(
                queryStore.search(guName, term, normalized, LIMIT));
        List<ComplexSearchItem> suggestions = items.isEmpty()
                ? withActiveAnnouncements(
                        queryStore.suggest(guName, term, normalized, SUGGEST_LIMIT))
                : List.of();
        return new ComplexSearchResponse(items, suggestions);
    }

    public ComplexDetail detail(String guName, String complexNorm) {
        ComplexDetail detail = queryStore.detail(
                        guName,
                        complexNorm,
                        Times.today(),
                        TREND_MONTHS,
                        SUMMARY_MONTHS)
                .orElseThrow(() -> new ApiException(
                        ErrorCode.INVALID_REGION, "해당 단지를 찾을 수 없습니다."));
        return detail.withRecentTransactions(
                transactionService.recentByComplex(guName, complexNorm, RECENT_TX_LIMIT));
    }

    private List<ComplexSearchItem> withActiveAnnouncements(List<ComplexSearchItem> items) {
        if (items.isEmpty()) {
            return items;
        }
        List<ComplexAnnouncementMatch> matches = queryStore.activeAnnouncements(
                items.stream().map(ComplexSearchItem::complexNorm).distinct().toList(),
                Times.today());
        if (matches.isEmpty()) {
            return items;
        }
        return items.stream().map(item -> {
            ComplexSearchItem.ActiveAnnouncement announcement = matches.stream()
                    .filter(match -> match.complexNorm().equals(item.complexNorm())
                            && (match.guName() == null || match.guName().equals(item.guName())))
                    .map(ComplexAnnouncementMatch::announcement)
                    .findFirst()
                    .orElse(null);
            return announcement == null ? item : item.withAnnouncement(announcement);
        }).toList();
    }

    private static String normalize(String term) {
        return term.replaceAll("[\\s()0-9차]", "");
    }
}
