package com.jipbyul.api.feed.application.port.out;

import com.jipbyul.api.feed.application.api.FeedEventCandidate;
import com.jipbyul.api.feed.application.api.FeedFreshness;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface FeedQueryStore {
    List<String> interestTypes(UUID anonymousId);

    List<FeedEventCandidate> urgentCandidates(LocalDate from, LocalDate until);

    Map<Long, Long> minimumDeposits(List<Long> announcementIds);

    FeedFreshness freshness();
}
