"""CURRENT_COMPLETED_OWNERSHIP Phase 2의 결정론적 shadow 계산 코어."""

from __future__ import annotations

from dataclasses import dataclass, replace
from datetime import date, datetime
from decimal import Decimal

POLICY_ORDER = (
    ("CO_A06", "A", 6, None),
    ("CO_A12", "A", 12, None),
    ("CO_B06_Y5", "B", 6, 5),
    ("CO_B12_Y5", "B", 12, 5),
    ("CO_B12_Y10", "B", 12, 10),
)


@dataclass(frozen=True)
class CompletedTarget:
    complex_id: str
    bjd_code: str
    area_m2: Decimal
    approval_year: int
    household_count: int


@dataclass(frozen=True)
class ComparableTransaction:
    transaction_revision_id: int
    complex_id: str | None
    bjd_code: str
    area_m2: Decimal | None
    price_manwon: Decimal | None
    contract_date: date
    known_at: datetime
    approval_year: int | None
    household_count: int | None
    distance_m: Decimal | None
    identity_status: str = "VERIFIED"
    property_type: str = "APARTMENT"
    property_interest: str = "COMPLETED_OWNERSHIP"
    source_status: str = "ACTIVE"
    dealing_type: str | None = None
    market_price_coverage: str = "COMPLETED_ASSET_TRANSACTION_PRICE"
    contract_index: Decimal | None = None


@dataclass(frozen=True)
class ReferenceTransaction:
    transaction_revision_id: int
    complex_key: str
    area_m2: Decimal
    price_manwon: Decimal
    contract_date: date
    dealing_type: str | None = None


@dataclass(frozen=True)
class ComparableEvidence:
    transaction_revision_id: int
    complex_id: str
    model_input_price: Decimal
    time_adjusted_price: Decimal
    candidate_value: Decimal


@dataclass(frozen=True)
class ComparableAudit:
    transaction_revision_id: int
    included: bool
    reason: str
    complex_id: str | None
    property_interest: str
    distance_m: Decimal | None
    model_input_price: Decimal | None = None
    time_adjusted_price: Decimal | None = None
    candidate_value: Decimal | None = None


@dataclass(frozen=True)
class ComparableResult:
    candidate_policy_id: str | None
    evidence_basis: str | None
    point_estimate_manwon: Decimal | None
    evidence_p25_manwon: Decimal | None
    evidence_p75_manwon: Decimal | None
    transaction_count: int
    distinct_complex_count: int
    included: tuple[ComparableEvidence, ...]
    unavailable_reason: str | None
    attempted_policies: tuple[str, ...]
    audited: tuple[ComparableAudit, ...] = ()


@dataclass(frozen=True)
class MarginResult:
    price_verdict: str
    market_low_manwon: Decimal | None
    market_median_manwon: Decimal | None
    market_high_manwon: Decimal | None
    margin_low_manwon: Decimal | None
    margin_median_manwon: Decimal | None
    margin_high_manwon: Decimal | None
    conservative_margin_ratio: Decimal | None
    unavailable_reason: str | None = None


def select_completed_comparables(
    *,
    target: CompletedTarget,
    transactions: list[ComparableTransaction],
    calculation_date: date,
    comparable_end_date: date,
    reference_index: Decimal,
) -> ComparableResult:
    """fallback 순서대로 최초 최소 증거 충족 policy를 선택한다."""
    if target.area_m2 <= 0 or target.household_count <= 0 or reference_index <= 0:
        return _unavailable("DATA_QUALITY_FAILED", ())

    attempted: list[str] = []
    provisional: ComparableResult | None = None
    for policy_id, basis, months, max_year_diff in POLICY_ORDER:
        attempted.append(policy_id)
        eligible = []
        exclusions: dict[int, str] = {}
        for transaction in transactions:
            reason = _exclusion_reason(
                target,
                transaction,
                calculation_date,
                comparable_end_date,
                months,
                basis,
                max_year_diff,
            )
            if reason is None:
                eligible.append(transaction)
            else:
                exclusions[transaction.transaction_revision_id] = reason
        evidence = tuple(
            _adjust(transaction, target.area_m2, reference_index)
            for transaction in eligible
        )
        distinct = len({item.complex_id for item in evidence})
        enough = len(evidence) >= 5 if basis == "A" else len(evidence) >= 10 and distinct >= 3
        if evidence and provisional is None:
            provisional = _comparable_result(
                policy_id=policy_id,
                basis=basis,
                evidence=evidence,
                transactions=transactions,
                exclusions=exclusions,
                unavailable_reason="INSUFFICIENT_COMPARABLES",
                attempted=tuple(attempted),
            )
        if not enough:
            continue

        return _comparable_result(
            policy_id=policy_id,
            basis=basis,
            evidence=evidence,
            transactions=transactions,
            exclusions=exclusions,
            unavailable_reason=None,
            attempted=tuple(attempted),
        )
    if provisional is not None:
        return replace(provisional, attempted_policies=tuple(attempted))

    final_policy = POLICY_ORDER[-1]
    exclusions = {
        transaction.transaction_revision_id: _exclusion_reason(
            target,
            transaction,
            calculation_date,
            comparable_end_date,
            final_policy[2],
            final_policy[1],
            final_policy[3],
        )
        or "ELIGIBLE_BUT_INSUFFICIENT_POOL"
        for transaction in transactions
    }
    return ComparableResult(
        None,
        None,
        None,
        None,
        None,
        0,
        0,
        (),
        "INSUFFICIENT_COMPARABLES",
        tuple(attempted),
        _audit_rows(transactions, (), exclusions),
    )


def select_new_supply_reference(
    *,
    target_area_m2: Decimal,
    transactions: list[ReferenceTransaction],
    comparable_end_date: date,
) -> ComparableResult:
    """입주 전 신축의 개인용 참고값을 같은 자치구 준공 APT 실거래로 만든다."""
    if target_area_m2 <= 0:
        return _unavailable("TARGET_AREA_INVALID", ())

    area_width = min(
        Decimal("5"),
        max(Decimal("2"), target_area_m2 * Decimal("0.10")),
    )
    attempted = []
    for months in (6, 12):
        policy_id = f"REF_GU{months:02d}"
        attempted.append(policy_id)
        start_date = _subtract_months(comparable_end_date, months)
        eligible = [
            item
            for item in transactions
            if start_date < item.contract_date <= comparable_end_date
            and item.dealing_type not in {"DIRECT", "직거래"}
            and abs(item.area_m2 - target_area_m2) <= area_width
        ]
        if not eligible:
            continue

        evidence = tuple(
            ComparableEvidence(
                transaction_revision_id=item.transaction_revision_id,
                complex_id=item.complex_key,
                model_input_price=item.price_manwon,
                time_adjusted_price=item.price_manwon,
                candidate_value=item.price_manwon / item.area_m2 * target_area_m2,
            )
            for item in eligible
        )
        grouped: dict[str, list[Decimal]] = {}
        for item in evidence:
            grouped.setdefault(item.complex_id, []).append(item.candidate_value)
        complex_medians = [
            _percentile(values, Decimal("0.5")) for values in grouped.values()
        ]
        audits = tuple(
            ComparableAudit(
                transaction_revision_id=item.transaction_revision_id,
                included=True,
                reason="INCLUDED_DISTRICT_REFERENCE",
                complex_id=None,
                property_interest="COMPLETED_OWNERSHIP",
                distance_m=None,
                model_input_price=evidence_item.model_input_price,
                time_adjusted_price=evidence_item.time_adjusted_price,
                candidate_value=evidence_item.candidate_value,
            )
            for item, evidence_item in zip(eligible, evidence, strict=True)
        )
        return ComparableResult(
            candidate_policy_id=policy_id,
            evidence_basis="COMPLETED_HOME_REFERENCE",
            point_estimate_manwon=_percentile(complex_medians, Decimal("0.5")),
            evidence_p25_manwon=_percentile(complex_medians, Decimal("0.25")),
            evidence_p75_manwon=_percentile(complex_medians, Decimal("0.75")),
            transaction_count=len(evidence),
            distinct_complex_count=len(grouped),
            included=evidence,
            unavailable_reason="REFERENCE_ONLY",
            attempted_policies=tuple(attempted),
            audited=audits,
        )
    return _unavailable("INSUFFICIENT_COMPARABLES", tuple(attempted))


def _comparable_result(
    *,
    policy_id: str,
    basis: str,
    evidence: tuple[ComparableEvidence, ...],
    transactions: list[ComparableTransaction],
    exclusions: dict[int, str],
    unavailable_reason: str | None,
    attempted: tuple[str, ...],
) -> ComparableResult:
    if basis == "A":
        distribution = [item.candidate_value for item in evidence]
        evidence_basis = "SAME_COMPLEX"
    else:
        grouped: dict[str, list[Decimal]] = {}
        for item in evidence:
            grouped.setdefault(item.complex_id, []).append(item.candidate_value)
        distribution = [_percentile(values, Decimal("0.5")) for values in grouped.values()]
        evidence_basis = "NEARBY_COMPARABLE_COMPLEX"
    return ComparableResult(
        candidate_policy_id=policy_id,
        evidence_basis=evidence_basis,
        point_estimate_manwon=_percentile(distribution, Decimal("0.5")),
        evidence_p25_manwon=_percentile(distribution, Decimal("0.25")),
        evidence_p75_manwon=_percentile(distribution, Decimal("0.75")),
        transaction_count=len(evidence),
        distinct_complex_count=len({item.complex_id for item in evidence}),
        included=evidence,
        unavailable_reason=unavailable_reason,
        attempted_policies=attempted,
        audited=_audit_rows(transactions, evidence, exclusions),
    )


def calculate_margin(
    *,
    point_estimate: Decimal,
    evidence_p25: Decimal,
    evidence_p75: Decimal,
    calibration_low: Decimal,
    calibration_high: Decimal,
    comparison_cost_low: Decimal | None,
    comparison_cost_high: Decimal | None,
    representative_comparison_cost: Decimal | None,
    price_range_coverage: str,
    cost_upper_bound_verified: bool,
) -> MarginResult:
    market_low = min(point_estimate * calibration_low, evidence_p25)
    market_high = max(point_estimate * calibration_high, evidence_p75)
    if market_low <= 0:
        return _margin_unavailable("DATA_QUALITY_FAILED")

    if price_range_coverage == "TOP_ONLY":
        if not cost_upper_bound_verified or comparison_cost_high is None:
            return _margin_unavailable("COST_BASIS_MISMATCH")
        margin_low = market_low - comparison_cost_high
        ratio = margin_low / market_low
        verdict = "ATTRACTIVE" if margin_low > 0 and ratio >= Decimal("0.15") else (
            "POSITIVE" if margin_low > 0 else "UNCERTAIN"
        )
        return MarginResult(
            verdict, market_low, point_estimate, market_high,
            margin_low, None, None, ratio, None,
        )

    if (
        comparison_cost_low is None
        or comparison_cost_high is None
        or representative_comparison_cost is None
    ):
        return _margin_unavailable("COST_BASIS_MISMATCH")
    margin_low = market_low - comparison_cost_high
    margin_median = point_estimate - representative_comparison_cost
    margin_high = market_high - comparison_cost_low
    ratio = margin_low / market_low
    if margin_low > 0:
        verdict = "ATTRACTIVE" if ratio >= Decimal("0.15") else "POSITIVE"
    elif margin_high < 0:
        verdict = "NEGATIVE"
    else:
        verdict = "UNCERTAIN"
    return MarginResult(
        verdict, market_low, point_estimate, market_high,
        margin_low, margin_median, margin_high, ratio, None,
    )


def _exclusion_reason(
    target: CompletedTarget,
    item: ComparableTransaction,
    calculation_date: date,
    end_date: date,
    months: int,
    basis: str,
    max_year_diff: int | None,
) -> str | None:
    start_date = _subtract_months(end_date, months)
    area_width = min(Decimal("5"), max(Decimal("2"), target.area_m2 * Decimal("0.10")))
    if item.property_type != "APARTMENT":
        return "PROPERTY_TYPE_MISMATCH"
    if item.property_interest != "COMPLETED_OWNERSHIP":
        return "PROPERTY_INTEREST_MISMATCH"
    if item.market_price_coverage != "COMPLETED_ASSET_TRANSACTION_PRICE":
        return "MARKET_PRICE_COVERAGE_MISMATCH"
    if item.source_status != "ACTIVE":
        return "SOURCE_NOT_ACTIVE"
    if item.identity_status != "VERIFIED":
        return "IDENTITY_NOT_VERIFIED"
    if item.dealing_type in {"DIRECT", "직거래"}:
        return "DIRECT_DEAL"
    if item.complex_id is None:
        return "COMPLEX_ID_MISSING"
    if item.area_m2 is None or item.area_m2 <= 0:
        return "AREA_INVALID"
    if abs(item.area_m2 - target.area_m2) > area_width:
        return "AREA_OUT_OF_RANGE"
    if item.price_manwon is None or item.price_manwon <= 0:
        return "PRICE_INVALID"
    if item.contract_index is None or item.contract_index <= 0:
        return "CONTRACT_INDEX_MISSING"
    if item.known_at.date() > calculation_date:
        return "KNOWN_AFTER_CALCULATION"
    if not (start_date < item.contract_date <= end_date):
        return "CONTRACT_DATE_OUT_OF_RANGE"
    if basis == "A":
        return None if item.complex_id == target.complex_id else "NOT_SAME_COMPLEX"
    if item.complex_id == target.complex_id:
        return "TARGET_COMPLEX_EXCLUDED"
    if item.bjd_code != target.bjd_code:
        return "BJD_MISMATCH"
    if item.distance_m is None:
        return "DISTANCE_MISSING"
    if item.distance_m > Decimal("2000"):
        return "DISTANCE_OUT_OF_RANGE"
    if item.approval_year is None:
        return "APPROVAL_YEAR_MISSING"
    if abs(item.approval_year - target.approval_year) > (max_year_diff or 0):
        return "APPROVAL_YEAR_OUT_OF_RANGE"
    if item.household_count is None or item.household_count <= 0:
        return "HOUSEHOLD_COUNT_MISSING"
    household_ratio = Decimal(item.household_count) / Decimal(target.household_count)
    if not Decimal("0.5") <= household_ratio <= Decimal("2.0"):
        return "HOUSEHOLD_RATIO_OUT_OF_RANGE"
    return None


def _audit_rows(
    transactions: list[ComparableTransaction],
    evidence: tuple[ComparableEvidence, ...],
    exclusions: dict[int, str],
) -> tuple[ComparableAudit, ...]:
    included = {item.transaction_revision_id: item for item in evidence}
    rows = []
    for transaction in transactions:
        selected = included.get(transaction.transaction_revision_id)
        rows.append(
            ComparableAudit(
                transaction_revision_id=transaction.transaction_revision_id,
                included=selected is not None,
                reason="INCLUDED" if selected else exclusions[transaction.transaction_revision_id],
                complex_id=transaction.complex_id,
                property_interest=transaction.property_interest,
                distance_m=transaction.distance_m,
                model_input_price=selected.model_input_price if selected else None,
                time_adjusted_price=selected.time_adjusted_price if selected else None,
                candidate_value=selected.candidate_value if selected else None,
            )
        )
    return tuple(rows)


def _adjust(
    transaction: ComparableTransaction,
    target_area: Decimal,
    reference_index: Decimal,
) -> ComparableEvidence:
    price = transaction.price_manwon or Decimal(0)
    area = transaction.area_m2 or Decimal(1)
    contract_index = transaction.contract_index or Decimal(1)
    adjusted = price * reference_index / contract_index
    return ComparableEvidence(
        transaction_revision_id=transaction.transaction_revision_id,
        complex_id=transaction.complex_id or "",
        model_input_price=price,
        time_adjusted_price=adjusted,
        candidate_value=adjusted / area * target_area,
    )


def _percentile(values: list[Decimal], percentile: Decimal) -> Decimal:
    ordered = sorted(values)
    if not ordered:
        raise ValueError("EMPTY_PERCENTILE")
    position = Decimal(len(ordered) - 1) * percentile
    lower = int(position)
    upper = min(lower + 1, len(ordered) - 1)
    fraction = position - Decimal(lower)
    return ordered[lower] + (ordered[upper] - ordered[lower]) * fraction


def _subtract_months(value: date, months: int) -> date:
    month_index = value.year * 12 + value.month - 1 - months
    year, month_zero = divmod(month_index, 12)
    month = month_zero + 1
    day = min(value.day, _days_in_month(year, month))
    return date(year, month, day)


def _days_in_month(year: int, month: int) -> int:
    next_month = date(year + (month == 12), 1 if month == 12 else month + 1, 1)
    return (next_month - date(year, month, 1)).days


def _unavailable(reason: str, attempted: tuple[str, ...]) -> ComparableResult:
    return ComparableResult(None, None, None, None, None, 0, 0, (), reason, attempted)


def _margin_unavailable(reason: str) -> MarginResult:
    return MarginResult("UNAVAILABLE", None, None, None, None, None, None, None, reason)
