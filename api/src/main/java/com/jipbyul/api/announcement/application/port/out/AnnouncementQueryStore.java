package com.jipbyul.api.announcement.application.port.out;

import com.jipbyul.api.announcement.application.api.AnnouncementQuery;
import com.jipbyul.api.announcement.application.api.AnnouncementDetail;
import com.jipbyul.api.announcement.application.api.AnnouncementSummary;
import java.util.List;
import java.util.Optional;

public interface AnnouncementQueryStore {
    List<AnnouncementSummary> find(AnnouncementQuery query, int limit, long offset);

    long count(AnnouncementQuery query);

    Optional<AnnouncementDetail> detail(long id);

    boolean regionExists(String guName);
}
