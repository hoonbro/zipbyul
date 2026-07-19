package com.jipbyul.api.source;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jipbyul.api.source.application.service.SourceQueryService;
import com.jipbyul.api.source.dto.SourceHealthItem;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/source-health")
public class SourceHealthController {
    private final SourceQueryService service;
    private final ObjectMapper objectMapper;
    public SourceHealthController(SourceQueryService service, ObjectMapper objectMapper) {
        this.service = service;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public List<SourceHealthItem> list() {
        return service.health().stream().map(item -> new SourceHealthItem(
                item.sourceCode(), item.name(), item.grade(), item.collectType(), item.lastSuccessAt(),
                item.lastFailureAt(), item.lastFailureReason(), item.lastStatus(), item.lastPartialAt(),
                json(item.lastFailureScope()), item.recentCollectCount(), item.consecutiveFailureCount(),
                item.count24h(), item.successRuns24h(), item.partialRuns24h(), item.failedRuns24h(),
                item.displayAvailable())).toList();
    }

    private JsonNode json(String value) {
        if (value == null) return null;
        try {
            return objectMapper.readTree(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("invalid source health JSON", e);
        }
    }
}
