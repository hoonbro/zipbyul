package com.jipbyul.api.admin.application.port.out;

import com.jipbyul.api.admin.application.api.ManualAnnouncementCommand;
import com.jipbyul.api.admin.application.api.ManualAnnouncementQueueView;
import java.util.List;
import java.util.Optional;

public interface ManualAnnouncementStore {
    ManualAnnouncementQueueView enqueue(ManualAnnouncementCommand command, String status);

    Optional<ManualAnnouncementCommand> findDraft(long id);

    Optional<ManualAnnouncementQueueView> publish(long id);

    List<ManualAnnouncementQueueView> list(int limit);

    boolean regionExists(String guName);
}
