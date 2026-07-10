package com.jipbyul.api.region;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/regions")
public class RegionController {

    private final RegionService service;

    public RegionController(RegionService service) {
        this.service = service;
    }

    /** gu 없으면 시/도 그룹(RegionGroups), 있으면 해당 구의 동 목록(RegionItem[]). */
    @GetMapping
    public Object list(@RequestParam(required = false) String gu) {
        if (gu == null || gu.isBlank()) {
            return service.groups();
        }
        return service.dongs(gu);
    }
}
