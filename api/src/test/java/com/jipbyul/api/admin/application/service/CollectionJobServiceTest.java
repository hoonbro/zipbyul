package com.jipbyul.api.admin.application.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.jipbyul.api.admin.application.port.out.CollectionJobStore;
import com.jipbyul.api.common.ApiException;
import org.junit.jupiter.api.Test;

class CollectionJobServiceTest {

    @Test
    void rejectsUnknownSourceBeforeQueueWrite() {
        CollectionJobStore store = mock(CollectionJobStore.class);
        CollectionJobService service = new CollectionJobService(store);

        assertThatThrownBy(() -> service.enqueue("unknown"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("applyhome/lh/molit/ecos");
        verifyNoInteractions(store);
    }

    @Test
    void enqueuesMarginShadowThroughTheDatabaseJobBoundary() {
        CollectionJobStore store = mock(CollectionJobStore.class);
        CollectionJobService service = new CollectionJobService(store);

        service.enqueue("margin_shadow");

        verify(store).enqueue("margin_shadow");
    }
}
