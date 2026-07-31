package com.jipbyul.api.announcement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jipbyul.api.announcement.application.api.AnnouncementQuery;
import com.jipbyul.api.announcement.application.port.out.AnnouncementQueryStore;
import com.jipbyul.api.margin.application.service.PrivateMarginViewService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AnnouncementServiceTest {

    @Test
    void legacyRankedGradeFilterAlwaysReturnsEmptyWithoutQueryingCandidates() {
        AnnouncementQueryStore store = mock(AnnouncementQueryStore.class);
        AnnouncementService service = new AnnouncementService(
                store, mock(PrivateMarginViewService.class));

        var response = service.list(filter(List.of("HIGH")), null, 0, 20);

        assertThat(response.items()).isEmpty();
        assertThat(response.totalCount()).isZero();
        verify(store, never()).find(any(), anyInt(), anyLong());
        verify(store, never()).count(any());
    }

    @Test
    void legacyUnavailableFilterUsesSaleSurfaceWithoutMarginCalculation() {
        AnnouncementQueryStore store = mock(AnnouncementQueryStore.class);
        when(store.count(any())).thenReturn(0L);
        when(store.find(any(), anyInt(), anyLong())).thenReturn(List.of());
        AnnouncementService service = new AnnouncementService(
                store, mock(PrivateMarginViewService.class));

        service.list(filter(List.of("UNAVAILABLE")), null, 0, 20);

        ArgumentCaptor<AnnouncementQuery> query = ArgumentCaptor.forClass(AnnouncementQuery.class);
        verify(store).count(query.capture());
        assertThat(query.getValue().presentationType()).isEqualTo("SALE");
    }

    private static AnnouncementFilter filter(List<String> grades) {
        return new AnnouncementFilter(
                null, null, null, null, null, null, null, null, null,
                grades, null, null, null, null);
    }
}
