package com.jipbyul.api.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.admin.application.api.CollectionJobView;
import com.jipbyul.api.admin.application.api.CollectionLogView;
import com.jipbyul.api.admin.application.service.CollectionJobService;
import com.jipbyul.api.admin.dto.CollectJobLog;
import com.jipbyul.api.admin.dto.CollectionJob;
import com.jipbyul.api.common.ApiException;
import com.jipbyul.api.common.ErrorCode;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 내부용 — 운영자가 수집 배치를 수동 큐잉한다. */
@RestController
@RequestMapping("/internal/admin/collect")
public class CollectionJobController {

    private final CollectionJobService service;
    private final ObjectMapper objectMapper;

    public CollectionJobController(CollectionJobService service, ObjectMapper objectMapper) {
        this.service = service;
        this.objectMapper = objectMapper;
    }

    @PostMapping
    public CollectionJob enqueue(@RequestBody CollectCommand command) {
        return response(service.enqueue(command.source()));
    }

    @GetMapping("/jobs")
    public List<CollectionJob> jobs(@RequestParam(defaultValue = "20") int limit) {
        return service.jobs(limit).stream().map(this::response).toList();
    }

    @GetMapping("/logs")
    public List<CollectJobLog> logs(@RequestParam(defaultValue = "30") int limit) {
        return service.logs(limit).stream().map(this::response).toList();
    }

    private CollectionJob response(CollectionJobView view) {
        return new CollectionJob(
                view.id(),
                view.source(),
                view.status(),
                view.requestedAt(),
                view.startedAt(),
                view.finishedAt(),
                view.message(),
                json(view.resultJson()));
    }

    private CollectJobLog response(CollectionLogView view) {
        return new CollectJobLog(
                view.id(),
                view.sourceCode(),
                view.status(),
                view.trigger(),
                view.fetchedCount(),
                view.newCount(),
                view.duplicateCount(),
                view.attemptedCount(),
                view.succeededCount(),
                view.failedCount(),
                view.excludedCount(),
                json(view.failureReasonsJson()),
                view.failureReason(),
                view.startedAt(),
                view.finishedAt());
    }

    private JsonNode json(String value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.readTree(value);
        } catch (JsonProcessingException e) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "저장된 수집 결과 JSON을 읽을 수 없습니다.");
        }
    }

    public record CollectCommand(String source) {}
}
