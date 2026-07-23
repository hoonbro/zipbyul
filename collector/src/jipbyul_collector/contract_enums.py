"""contracts/enums.yaml과 자동 동등성 검사하는 Collector 경계 enum."""

EVENT_TYPES = frozenset({
    "ANNOUNCEMENT_NEW",
    "APPLICATION_START",
    "APPLICATION_DEADLINE",
    "DOCUMENT_SUBMIT",
    "WINNER_ANNOUNCEMENT",
    "CONTRACT",
    "RATE_DECISION",
    "TRANSACTION_NEW",
    "MARKET_INDEX_UPDATED",
    "POLICY_ANNOUNCEMENT",
    "NEWS_IMPORTANT",
})

ANNOUNCEMENT_SCHEDULE_TYPES = frozenset({
    "APPLICATION",
    "DOCUMENT_RESULT",
    "DOCUMENT_SUBMIT",
    "WINNER_ANNOUNCEMENT",
    "CONTRACT",
    "HOUSE_VIEW",
})

SUPPLY_TYPES = frozenset({
    "PRIVATE_SALE",
    "UNRANKED",
    "OFFICETEL",
    "PUBLIC_SALE",
    "HAPPY_HOUSE",
    "NATIONAL_RENTAL",
    "PURCHASE_RENTAL",
    "JEONSE_RENTAL",
    "YOUTH_SAFE_HOUSE",
    "LONG_TERM_JEONSE",
})

TRADE_TYPES = frozenset({"SALE", "JEONSE", "MONTHLY", "PRESALE"})
COLLECTION_STATUSES = frozenset({"SUCCESS", "PARTIAL", "FAILED"})
PRESENTATION_TYPES = frozenset({"SALE", "COMPLEX_RENTAL", "SCATTERED_RENTAL"})
RECRUITMENT_TYPES = frozenset({"NEW", "WAITLIST", "ADDITIONAL", "ROLLING"})
ANNOUNCEMENT_SITE_KINDS = frozenset({"COMPLEX", "PROPERTY"})


def require_contract_value(name: str, value: str | None, allowed: frozenset[str]) -> None:
    if value is not None and value not in allowed:
        raise ValueError(f"지원하지 않는 {name}: {value}")
