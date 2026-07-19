package com.jipbyul.api.calendar;

import com.jipbyul.api.calendar.dto.CalendarItemDto;
import com.jipbyul.api.common.Times;
import com.jipbyul.api.region.adapter.in.web.RegionScopeParser;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/calendar")
public class CalendarController {

    private final CalendarService service;

    public CalendarController(CalendarService service) {
        this.service = service;
    }

    @GetMapping
    public List<CalendarItemDto> calendar(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) List<String> types,
            @RequestParam(required = false) String region,
            @RequestParam(required = false) String scope,
            @RequestHeader(name = "X-Anonymous-Id", required = false) UUID anonymousId) {
        LocalDate effectiveFrom = from != null ? from : Times.today();
        LocalDate effectiveTo = to != null ? to : effectiveFrom.plusDays(30);
        List<String> effectiveTypes = types != null && !types.isEmpty() ? types
                : type != null && !type.isBlank() ? List.of(type) : List.of();
        return service.find(
                effectiveFrom,
                effectiveTo,
                effectiveTypes,
                region,
                RegionScopeParser.parse(scope),
                anonymousId);
    }
}
