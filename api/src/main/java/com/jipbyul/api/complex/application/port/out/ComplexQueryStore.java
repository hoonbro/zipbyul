package com.jipbyul.api.complex.application.port.out;

import com.jipbyul.api.complex.application.api.ComplexAnnouncementMatch;
import com.jipbyul.api.complex.application.api.ComplexDetail;
import com.jipbyul.api.complex.application.api.ComplexSearchItem;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface ComplexQueryStore {
    List<ComplexSearchItem> search(
            String guName, String term, String normalizedTerm, int limit);

    List<ComplexSearchItem> suggest(
            String guName, String term, String normalizedTerm, int limit);

    List<ComplexAnnouncementMatch> activeAnnouncements(
            List<String> complexNorms, LocalDate today);

    Optional<ComplexDetail> detail(
            String guName,
            String complexNorm,
            LocalDate today,
            int trendMonths,
            int summaryMonths);
}
