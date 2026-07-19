package com.jipbyul.api.admin.application.port.out;

import com.jipbyul.api.admin.application.api.CollectionJobView;
import com.jipbyul.api.admin.application.api.CollectionLogView;
import java.util.List;

public interface CollectionJobStore {
    CollectionJobView enqueue(String source);

    List<CollectionJobView> jobs(int limit);

    List<CollectionLogView> logs(int limit);
}
