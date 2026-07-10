package com.jipbyul.api.marketindex;

import com.jipbyul.api.marketindex.dto.HousePriceOutlookResponse;
import com.jipbyul.api.marketindex.dto.SelfIndexResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/market-index")
public class MarketIndexController {

    private final MarketIndexService service;

    public MarketIndexController(MarketIndexService service) {
        this.service = service;
    }

    @GetMapping("/house-price-outlook")
    public HousePriceOutlookResponse housePriceOutlook(
            @RequestParam(defaultValue = "SEOUL") String region) {
        return service.housePriceOutlook(region);
    }

    @GetMapping("/market-temp")
    public SelfIndexResponse marketTemp(
            @RequestParam(defaultValue = "SEOUL") String region,
            @RequestParam(defaultValue = "12w") String range) {
        return service.selfIndex("MARKET_TEMP", region, range);
    }

    @GetMapping("/jeonse-temp")
    public SelfIndexResponse jeonseTemp(
            @RequestParam(defaultValue = "SEOUL") String region,
            @RequestParam(defaultValue = "12w") String range) {
        return service.selfIndex("JEONSE_TEMP", region, range);
    }
}
