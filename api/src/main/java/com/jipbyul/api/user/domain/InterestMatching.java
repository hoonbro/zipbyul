package com.jipbyul.api.user.domain;

import java.util.Collection;
import java.util.Map;

public final class InterestMatching {
    private static final Map<String, InterestType> SUPPLY_TO_INTEREST = Map.ofEntries(
            Map.entry("PRIVATE_SALE", InterestType.PRIVATE_SALE_SUB),
            Map.entry("OFFICETEL", InterestType.PRIVATE_SALE_SUB),
            Map.entry("PUBLIC_SALE", InterestType.PRIVATE_SALE_SUB),
            Map.entry("UNRANKED", InterestType.UNRANKED_SUB),
            Map.entry("HAPPY_HOUSE", InterestType.HAPPY_HOUSE),
            Map.entry("NATIONAL_RENTAL", InterestType.HAPPY_HOUSE),
            Map.entry("PURCHASE_RENTAL", InterestType.PURCHASE_RENTAL),
            Map.entry("JEONSE_RENTAL", InterestType.PURCHASE_RENTAL),
            Map.entry("YOUTH_SAFE_HOUSE", InterestType.YOUTH_SAFE_HOUSE),
            Map.entry("LONG_TERM_JEONSE", InterestType.LONG_TERM_JEONSE));

    private InterestMatching() {}

    public static InterestType forSupplyType(String supplyType) {
        return supplyType == null ? null : SUPPLY_TO_INTEREST.get(supplyType);
    }

    public static boolean matches(Collection<String> userInterestTypes, String supplyType) {
        InterestType mapped = forSupplyType(supplyType);
        return mapped != null && userInterestTypes.contains(mapped.name());
    }
}
