package com.jipbyul.api.notification.domain;

import java.util.Collection;
import com.jipbyul.api.user.domain.InterestMatching;
import com.jipbyul.api.user.domain.InterestType;

public final class NotificationPolicy {

    private NotificationPolicy() {}

    public static DeliveryDecision decide(
            String eventType,
            String alertLevel,
            boolean txAlertOptin,
            boolean regionMatch,
            boolean transactionNarrowMatch,
            boolean locationBound,
            int finalScore) {
        if ("TRANSACTION_NEW".equals(eventType)) {
            return txAlertOptin && transactionNarrowMatch && finalScore >= 4
                    ? DeliveryDecision.IMMEDIATE : DeliveryDecision.DIGEST;
        }
        if (locationBound && !regionMatch) {
            return "REGION_ONLY".equals(alertLevel)
                    ? DeliveryDecision.IGNORE : DeliveryDecision.DIGEST;
        }
        return switch (alertLevel) {
            case "ALL" -> DeliveryDecision.IMMEDIATE;
            case "IMPORTANT_ONLY" -> finalScore >= 4
                    ? DeliveryDecision.IMMEDIATE : DeliveryDecision.DIGEST;
            case "DEADLINE_ONLY" -> "APPLICATION_DEADLINE".equals(eventType)
                    ? DeliveryDecision.IMMEDIATE : DeliveryDecision.DIGEST;
            case "REGION_ONLY" -> !regionMatch
                    ? DeliveryDecision.IGNORE
                    : finalScore >= 4 ? DeliveryDecision.IMMEDIATE : DeliveryDecision.DIGEST;
            case "DAILY_DIGEST_ONLY" -> DeliveryDecision.DIGEST;
            default -> DeliveryDecision.DIGEST;
        };
    }

    public static int finalScore(int baseScore, boolean regionMatch, boolean complexMatch, boolean typeMatch) {
        int delta = (regionMatch ? 2 : 0) + (complexMatch ? 4 : 0) + (typeMatch ? 2 : 0);
        return Math.max(0, Math.min(10, baseScore + delta));
    }

    public static boolean typeMatches(String eventType, String supplyType, Collection<String> interests) {
        String code = interestCode(eventType, supplyType);
        return code != null && interests.contains(code);
    }

    public static String interestCode(String eventType, String supplyType) {
        return switch (eventType) {
            case "TRANSACTION_NEW" -> "TRANSACTION";
            case "RATE_DECISION" -> "POLICY_RATE";
            case "MARKET_INDEX_UPDATED" -> "HOUSE_PRICE_OUTLOOK";
            default -> {
                InterestType type = InterestMatching.forSupplyType(supplyType);
                yield type == null ? null : type.name();
            }
        };
    }
}
