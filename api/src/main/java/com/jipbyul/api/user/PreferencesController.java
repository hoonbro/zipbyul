package com.jipbyul.api.user;

import com.jipbyul.api.user.dto.PreferencesRequest;
import com.jipbyul.api.user.dto.PreferencesResponse;
import com.jipbyul.api.user.application.api.PreferenceCommand;
import com.jipbyul.api.user.application.api.PreferenceView;
import com.jipbyul.api.user.dto.WatchRegionDto;
import java.time.LocalTime;
import java.util.List;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/preferences")
public class PreferencesController {

    private final PreferencesService service;

    public PreferencesController(PreferencesService service) {
        this.service = service;
    }

    @GetMapping
    public PreferencesResponse get(@RequestHeader("X-Anonymous-Id") UUID anonymousId) {
        return response(service.get(anonymousId));
    }

    @PutMapping
    public PreferencesResponse update(
            @RequestHeader("X-Anonymous-Id") UUID anonymousId,
            @Valid @RequestBody PreferencesRequest request) {
        PreferenceCommand command = new PreferenceCommand(
                request.alertLevel(), request.interestTypes() == null ? List.of() : request.interestTypes(),
                Boolean.TRUE.equals(request.txAlertOptin()), request.dailyDigestEnabled() == null
                        || request.dailyDigestEnabled(),
                request.dailyDigestTime() == null ? LocalTime.of(8, 0) : request.dailyDigestTime(),
                request.dndStart() == null ? LocalTime.of(22, 0) : request.dndStart(),
                request.dndEnd() == null ? LocalTime.of(8, 0) : request.dndEnd(),
                request.watchRegions() == null ? List.of() : request.watchRegions().stream()
                        .map(WatchRegionDto::guName).toList());
        return response(service.update(anonymousId, command));
    }

    private PreferencesResponse response(PreferenceView view) {
        return new PreferencesResponse(
                view.anonymousId(), view.alertLevel(), view.interestTypes(), view.txAlertOptin(),
                view.dailyDigestEnabled(), view.dailyDigestTime(), view.dndStart(), view.dndEnd(),
                view.watchRegions().stream().map(region -> new WatchRegionDto(
                        region.guName(), region.sidoName())).toList(), view.updatedAt());
    }
}
