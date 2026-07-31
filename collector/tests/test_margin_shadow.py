"""Phase 2 CURRENT_COMPLETED_OWNERSHIP shadow 산식 golden fixture."""

from datetime import date, datetime, timezone
from decimal import Decimal

from jipbyul_collector.margin.shadow import (
    ComparableTransaction,
    CompletedTarget,
    ReferenceTransaction,
    calculate_margin,
    select_completed_comparables,
    select_new_supply_reference,
)

TARGET = CompletedTarget("target", "1111010100", Decimal("84"), 2020, 500)
NOW = datetime(2026, 7, 20, tzinfo=timezone.utc)


def test_falls_back_from_a06_to_a12_and_applies_index_and_area():
    rows = [
        _tx(i, "target", 100_000 + i * 1_000, date(2026, 3, i + 1))
        for i in range(4)
    ]
    rows.append(_tx(10, "target", 90_000, date(2025, 11, 1), area="80", index="90"))

    result = select_completed_comparables(
        target=TARGET,
        transactions=rows,
        calculation_date=date(2026, 7, 20),
        comparable_end_date=date(2026, 6, 30),
        reference_index=Decimal("100"),
    )

    assert result.candidate_policy_id == "CO_A12"
    assert result.attempted_policies == ("CO_A06", "CO_A12")
    assert result.transaction_count == 5
    adjusted_old = Decimal("90000") * Decimal("100") / Decimal("90") / Decimal("80") * Decimal("84")
    expected = sorted([Decimal(100_000 + i * 1_000) for i in range(4)] + [adjusted_old])[2]
    assert result.point_estimate_manwon == expected


def test_b_stage_weights_each_complex_equally():
    rows = [
        _tx(i, "many", 100_000, date(2026, 5, min(i + 1, 28)), distance="500")
        for i in range(8)
    ]
    rows.extend(
        [
            _tx(20, "second", 200_000, date(2026, 5, 20), distance="800"),
            _tx(21, "third", 300_000, date(2026, 5, 21), distance="1200"),
        ]
    )

    result = select_completed_comparables(
        target=TARGET,
        transactions=rows,
        calculation_date=date(2026, 7, 20),
        comparable_end_date=date(2026, 6, 30),
        reference_index=Decimal("100"),
    )

    assert result.candidate_policy_id == "CO_B06_Y5"
    assert result.transaction_count == 10
    assert result.distinct_complex_count == 3
    assert result.point_estimate_manwon == Decimal("200000")
    assert result.evidence_p25_manwon == Decimal("150000")
    assert result.evidence_p75_manwon == Decimal("250000")


def test_ineligible_rows_do_not_satisfy_minimum_evidence():
    rows = [
        _tx(i, "target", 100_000, date(2026, 5, i + 1), dealing_type="DIRECT")
        for i in range(5)
    ]

    result = select_completed_comparables(
        target=TARGET,
        transactions=rows,
        calculation_date=date(2026, 7, 20),
        comparable_end_date=date(2026, 6, 30),
        reference_index=Decimal("100"),
    )

    assert result.unavailable_reason == "INSUFFICIENT_COMPARABLES"
    assert result.attempted_policies[-1] == "CO_B12_Y10"
    assert result.point_estimate_manwon is None
    assert result.transaction_count == 0


def test_insufficient_pool_keeps_private_provisional_estimate_without_passing_gate():
    rows = [
        _tx(i, "target", 100_000 + i * 1_000, date(2026, 5, i + 1))
        for i in range(4)
    ]

    result = select_completed_comparables(
        target=TARGET,
        transactions=rows,
        calculation_date=date(2026, 7, 20),
        comparable_end_date=date(2026, 6, 30),
        reference_index=Decimal("100"),
    )

    assert result.unavailable_reason == "INSUFFICIENT_COMPARABLES"
    assert result.candidate_policy_id == "CO_A06"
    assert result.attempted_policies[-1] == "CO_B12_Y10"
    assert result.point_estimate_manwon == Decimal("101500")
    assert result.transaction_count == 4
    assert result.distinct_complex_count == 1
    assert len(result.included) == 4
    assert {row.reason for row in result.audited if row.included} == {"INCLUDED"}


def test_new_supply_reference_weights_district_complexes_equally_and_scales_area():
    rows = [
        ReferenceTransaction(i, "many", Decimal("60"), Decimal("90000"), date(2026, 5, i + 1))
        for i in range(4)
    ]
    rows.extend(
        [
            ReferenceTransaction(10, "second", Decimal("60"), Decimal("120000"), date(2026, 5, 10)),
            ReferenceTransaction(11, "third", Decimal("60"), Decimal("150000"), date(2026, 5, 11)),
        ]
    )

    result = select_new_supply_reference(
        target_area_m2=Decimal("59"),
        transactions=rows,
        comparable_end_date=date(2026, 6, 16),
    )

    assert result.candidate_policy_id == "REF_GU06"
    assert result.evidence_basis == "COMPLETED_HOME_REFERENCE"
    assert result.unavailable_reason == "REFERENCE_ONLY"
    assert result.transaction_count == 6
    assert result.distinct_complex_count == 3
    assert result.point_estimate_manwon == Decimal("118000")


def test_top_only_never_returns_negative_and_requires_verified_global_upper_bound():
    unavailable = calculate_margin(
        point_estimate=Decimal("100000"),
        evidence_p25=Decimal("90000"),
        evidence_p75=Decimal("110000"),
        calibration_low=Decimal("0.9"),
        calibration_high=Decimal("1.1"),
        comparison_cost_low=None,
        comparison_cost_high=Decimal("120000"),
        representative_comparison_cost=None,
        price_range_coverage="TOP_ONLY",
        cost_upper_bound_verified=False,
    )
    uncertain = calculate_margin(
        point_estimate=Decimal("100000"),
        evidence_p25=Decimal("90000"),
        evidence_p75=Decimal("110000"),
        calibration_low=Decimal("0.9"),
        calibration_high=Decimal("1.1"),
        comparison_cost_low=None,
        comparison_cost_high=Decimal("120000"),
        representative_comparison_cost=None,
        price_range_coverage="TOP_ONLY",
        cost_upper_bound_verified=True,
    )

    assert unavailable.price_verdict == "UNAVAILABLE"
    assert unavailable.unavailable_reason == "COST_BASIS_MISMATCH"
    assert uncertain.price_verdict == "UNCERTAIN"
    assert uncertain.margin_high_manwon is None


def test_full_range_verdict_uses_unrounded_conservative_margin():
    result = calculate_margin(
        point_estimate=Decimal("100000"),
        evidence_p25=Decimal("90000"),
        evidence_p75=Decimal("110000"),
        calibration_low=Decimal("0.95"),
        calibration_high=Decimal("1.05"),
        comparison_cost_low=Decimal("70000"),
        comparison_cost_high=Decimal("76000"),
        representative_comparison_cost=Decimal("73000"),
        price_range_coverage="FULL",
        cost_upper_bound_verified=True,
    )

    assert result.market_low_manwon == Decimal("90000")
    assert result.margin_low_manwon == Decimal("14000")
    assert result.conservative_margin_ratio == Decimal("14000") / Decimal("90000")
    assert result.price_verdict == "ATTRACTIVE"


def _tx(
    tx_id: int,
    complex_id: str,
    price: int,
    contract_date: date,
    *,
    area: str = "84",
    index: str = "100",
    distance: str = "0",
    dealing_type: str | None = None,
) -> ComparableTransaction:
    return ComparableTransaction(
        transaction_revision_id=tx_id,
        complex_id=complex_id,
        bjd_code=TARGET.bjd_code,
        area_m2=Decimal(area),
        price_manwon=Decimal(price),
        contract_date=contract_date,
        known_at=NOW,
        approval_year=2021,
        household_count=600,
        distance_m=Decimal(distance),
        dealing_type=dealing_type,
        contract_index=Decimal(index),
    )
