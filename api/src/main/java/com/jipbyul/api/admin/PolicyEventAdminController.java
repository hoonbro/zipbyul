package com.jipbyul.api.admin;

import com.jipbyul.api.admin.application.api.PolicyEventView;
import com.jipbyul.api.admin.application.service.PolicyEventService;
import java.time.LocalDate;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 내부용 — 운영자가 비기준금리 정책 일정을 수동 등록한다. */
@RestController
@RequestMapping("/internal/admin/policy")
public class PolicyEventAdminController {

    private final PolicyEventService service;

    public PolicyEventAdminController(PolicyEventService service) {
        this.service = service;
    }

    @PostMapping
    public PolicyEventItem create(@RequestBody PolicyCommand command) {
        return response(service.create(
                command.title(), command.eventDate(), command.sourceUrl(), command.isSeoulWide()));
    }

    @GetMapping
    public List<PolicyEventItem> list(@RequestParam(defaultValue = "20") int limit) {
        return service.list(limit).stream().map(PolicyEventAdminController::response).toList();
    }

    private static PolicyEventItem response(PolicyEventView view) {
        return new PolicyEventItem(
                view.id(),
                view.eventType(),
                view.title(),
                view.eventDate(),
                view.seoulWide(),
                view.sourceUrl());
    }

    public record PolicyCommand(String title, LocalDate eventDate, String sourceUrl, Boolean isSeoulWide) {}

    public record PolicyEventItem(
            long id, String eventType, String title, LocalDate eventDate,
            boolean isSeoulWide, String sourceUrl) {}
}
