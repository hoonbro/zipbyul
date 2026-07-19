package com.jipbyul.api.admin.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jipbyul.api.admin.application.api.ManualAnnouncementCommand;
import com.jipbyul.api.admin.application.api.ManualAnnouncementQueueView;
import com.jipbyul.api.admin.application.port.out.ManualAnnouncementStore;
import com.jipbyul.api.common.ApiException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ManualAnnouncementServiceTest {

    @Test
    void rejectsUnsupportedRegionBeforeQueueWrite() {
        ManualAnnouncementStore store = mock(ManualAnnouncementStore.class);
        ManualAnnouncementService service = new ManualAnnouncementService(store);
        ManualAnnouncementCommand command = validCommand();
        when(store.regionExists("강남구")).thenReturn(false);

        assertThatThrownBy(() -> service.enqueue(command, false))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("지원하지 않는 자치구");
        verify(store, never()).enqueue(any(), anyString());
    }

    @Test
    void validatesStoredDraftBeforePublishing() {
        ManualAnnouncementStore store = mock(ManualAnnouncementStore.class);
        ManualAnnouncementService service = new ManualAnnouncementService(store);
        ManualAnnouncementCommand command = validCommand();
        ManualAnnouncementQueueView published = new ManualAnnouncementQueueView(
                7L, "PENDING", null, null, OffsetDateTime.now(), null,
                command.title(), command.supplyType(), command.guName());
        when(store.findDraft(7L)).thenReturn(Optional.of(command));
        when(store.regionExists("강남구")).thenReturn(true);
        when(store.publish(7L)).thenReturn(Optional.of(published));

        assertThat(service.publish(7L)).isEqualTo(published);
        verify(store).publish(7L);
    }

    private static ManualAnnouncementCommand validCommand() {
        return new ManualAnnouncementCommand(
                "공공임대 공고",
                "HAPPY_HOUSE",
                "강남구",
                null,
                "2026-08-01",
                "2026-08-10",
                null,
                null,
                "https://example.com/notice",
                null,
                List.of(),
                null,
                List.of(),
                "2026-07-16",
                null,
                null,
                null);
    }
}
