package com.jipbyul.api.announcement;

import com.jipbyul.api.announcement.dto.AnnouncementDetail;
import com.jipbyul.api.announcement.dto.AnnouncementListResponse;
import com.jipbyul.api.region.RegionScope;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/announcements")
public class AnnouncementController {

    private final AnnouncementService service;

    public AnnouncementController(AnnouncementService service) {
        this.service = service;
    }

    @GetMapping
    public AnnouncementListResponse list(
            @RequestParam(required = false) String region,
            @RequestParam(required = false) List<String> regions,
            @RequestParam(required = false) String scope,
            @RequestHeader(name = "X-Anonymous-Id", required = false) UUID anonymousId,
            @RequestParam(required = false) String supplyType,
            @RequestParam(required = false) List<String> supplyTypes,
            @RequestParam(required = false) String providerCode,
            @RequestParam(required = false) String presentationType,
            @RequestParam(required = false) String recruitmentType,
            @RequestParam(required = false) List<String> targetGroups,
            @RequestParam(required = false) List<String> marginGrades,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer deadlineWithin,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        int boundedPage = Math.max(page, 0);
        int boundedSize = Math.min(Math.max(size, 1), 100);
        return service.list(new AnnouncementFilter(
                region, regions, RegionScope.parse(scope), supplyType, supplyTypes,
                providerCode, presentationType, recruitmentType, targetGroups,
                marginGrades, AnnouncementStatus.parse(status), deadlineWithin),
                anonymousId, boundedPage, boundedSize);
    }

    @GetMapping("/{id}")
    public AnnouncementDetail detail(@PathVariable long id) {
        return service.detail(id);
    }
}
