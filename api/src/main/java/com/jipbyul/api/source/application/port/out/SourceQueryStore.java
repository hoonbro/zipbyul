package com.jipbyul.api.source.application.port.out;

import com.jipbyul.api.source.application.api.SourceHealthView;
import com.jipbyul.api.source.application.api.SourceStatusView;
import java.util.List;

public interface SourceQueryStore {
    List<SourceStatusView> statuses();
    List<SourceHealthView> health();
}
