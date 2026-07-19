package com.jipbyul.api.source;

import com.jipbyul.api.source.application.service.SourceQueryService;
import com.jipbyul.api.source.dto.SourceStatusItem;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/source-status")
public class SourceStatusController {
    private final SourceQueryService service;
    public SourceStatusController(SourceQueryService service) { this.service = service; }

    @GetMapping
    public List<SourceStatusItem> list() {
        return service.statuses().stream().map(item -> new SourceStatusItem(
                item.sourceCode(), item.name(), item.grade(), item.lastSuccessAt(), item.displayAvailable()))
                .toList();
    }
}
