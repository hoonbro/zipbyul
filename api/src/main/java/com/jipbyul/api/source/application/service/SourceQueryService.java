package com.jipbyul.api.source.application.service;

import com.jipbyul.api.source.application.api.SourceHealthView;
import com.jipbyul.api.source.application.api.SourceStatusView;
import com.jipbyul.api.source.application.port.out.SourceQueryStore;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class SourceQueryService {
    private final SourceQueryStore store;
    public SourceQueryService(SourceQueryStore store) { this.store = store; }
    public List<SourceStatusView> statuses() { return store.statuses(); }
    public List<SourceHealthView> health() { return store.health(); }
}
