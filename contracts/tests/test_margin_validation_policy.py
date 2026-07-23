from datetime import date
from pathlib import Path

import yaml

ROOT = Path(__file__).parents[2]
POLICY = ROOT / "contracts/margin-validation-policy-v1.yaml"


def _month(value: str) -> int:
    year, month = (int(part) for part in value.split("-"))
    return year * 12 + month


def test_margin_validation_v1_is_temporal_locked_and_fail_closed():
    policy = yaml.safe_load(POLICY.read_text(encoding="utf-8"))

    assert policy["version"] == "margin-validation-v1"
    assert policy["status"] == "SHADOW_ONLY"
    assert policy["timezone"] == "Asia/Seoul"
    assert policy["scope"]["valuationBasis"] == "CURRENT_COMPLETED_OWNERSHIP"
    assert policy["scope"]["rightsEnabled"] is False

    history = policy["history"]
    split = history["split"]
    assert history["minimumContiguousKnownAtMonths"] == 36
    assert sum(split.values()) == 36
    assert split["lockedOutOfTimeTestMonths"] == 12
    assert history["rollingOrigin"] is True
    assert history["currentResponseMayBackfillPastVintage"] is False

    actual = policy["actualPrice"]
    assert actual["windowDaysBefore"] == 30
    assert actual["windowDaysAfter"] == 30
    assert actual["cancellationMaturityDays"] == 90
    assert actual["excludeAnswerTransactionsFromCandidates"] is True


def test_margin_validation_v1_golden_periods_are_non_overlapping_and_exact():
    policy = yaml.safe_load(POLICY.read_text(encoding="utf-8"))
    golden = policy["goldenCase"]
    design_start, design_end = golden["designPeriod"]
    calibration_start, calibration_end = golden["intervalCalibrationPeriod"]
    test_start, test_end = golden["lockedOutOfTimeTestPeriod"]

    assert _month(design_end) + 1 == _month(calibration_start)
    assert _month(calibration_end) + 1 == _month(test_start)
    assert _month(design_end) - _month(design_start) + 1 == 18
    assert _month(calibration_end) - _month(calibration_start) + 1 == 6
    assert _month(test_end) - _month(test_start) + 1 == 12
    assert date.fromisoformat(str(golden["calculationDate"])) == date(2025, 12, 31)
    assert golden["expected"]["rightsEligible"] is False
    assert golden["expected"]["requireVerifiedProjectComplexCrosswalk"] is True
