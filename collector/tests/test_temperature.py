"""자체 지수 점수 헬퍼 단위 테스트 (DB 무관 순수 함수)."""
from datetime import date

from jipbyul_collector.indices.temperature import (
    band_of,
    clamp,
    last_monday,
    momentum_score,
    ratio_score,
)


def test_clamp_bounds():
    assert clamp(-10) == 0.0
    assert clamp(150) == 100.0
    assert clamp(42) == 42.0


def test_momentum_score_flat_is_50():
    assert momentum_score(100, 100, scale=50) == 50.0


def test_momentum_score_increase_above_50():
    # 거래량 20% 증가, scale 50 → 50 + 0.2*50 = 60
    assert momentum_score(120, 100, scale=50) == 60.0


def test_momentum_score_decrease_below_50():
    assert momentum_score(80, 100, scale=50) == 40.0


def test_momentum_score_zero_prev_is_neutral():
    assert momentum_score(50, 0, scale=50) == 50.0


def test_momentum_score_clamped():
    # 3배 증가라도 100 상한
    assert momentum_score(300, 100, scale=200) == 100.0


def test_ratio_score_maps_jeonse_ratio():
    assert ratio_score(0.5) == 50.0
    assert ratio_score(0.65) == 65.0
    assert ratio_score(0.9) == 90.0


def test_band_of_thresholds():
    assert band_of(30) == "냉각"
    assert band_of(44.9) == "냉각"
    assert band_of(45) == "안정"
    assert band_of(54.9) == "안정"
    assert band_of(55) == "온기"
    assert band_of(69.9) == "온기"
    assert band_of(70) == "과열"


def test_last_monday():
    # 2026-07-08 은 수요일 → 같은 주 월요일 2026-07-06
    assert last_monday(date(2026, 7, 8)) == date(2026, 7, 6)
    # 월요일은 그대로
    assert last_monday(date(2026, 7, 6)) == date(2026, 7, 6)
    # 일요일 2026-07-12 → 2026-07-06
    assert last_monday(date(2026, 7, 12)) == date(2026, 7, 6)
