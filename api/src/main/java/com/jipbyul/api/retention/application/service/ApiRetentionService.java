package com.jipbyul.api.retention.application.service;

import com.jipbyul.api.retention.application.api.RetentionResult;
import com.jipbyul.api.retention.application.port.out.RetentionStore;
import org.springframework.stereotype.Service;

@Service
public class ApiRetentionService {

    static final int MAX_BATCH_SIZE = 5_000;

    private final RetentionStore store;

    public ApiRetentionService(RetentionStore store) {
        this.store = store;
    }

    public RetentionResult runOnce() {
        return store.deleteEligible(MAX_BATCH_SIZE);
    }
}
