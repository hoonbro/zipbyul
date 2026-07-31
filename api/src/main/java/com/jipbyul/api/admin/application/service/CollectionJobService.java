package com.jipbyul.api.admin.application.service;

import com.jipbyul.api.admin.application.api.CollectionJobView;
import com.jipbyul.api.admin.application.api.CollectionLogView;
import com.jipbyul.api.admin.application.port.out.CollectionJobStore;
import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class CollectionJobService {

    private static final Set<String> ALLOWED_SOURCES =
            Set.of("applyhome", "lh", "molit", "ecos", "margin_shadow");

    private final CollectionJobStore store;

    public CollectionJobService(CollectionJobStore store) {
        this.store = store;
    }

    public CollectionJobView enqueue(String requestedSource) {
        String source = requestedSource == null ? "" : requestedSource.trim();
        if (!ALLOWED_SOURCES.contains(source)) {
            throw new ApiException(
                    ErrorCode.INVALID_ENUM,
                    "source는 applyhome/lh/molit/ecos/margin_shadow 중 하나여야 합니다.");
        }
        return store.enqueue(source);
    }

    public List<CollectionJobView> jobs(int limit) {
        return store.jobs(Math.min(Math.max(limit, 1), 100));
    }

    public List<CollectionLogView> logs(int limit) {
        return store.logs(Math.min(Math.max(limit, 1), 200));
    }
}
