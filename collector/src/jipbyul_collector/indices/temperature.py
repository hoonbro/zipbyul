"""집별 자체 산출 지수 — 시장온도(MARKET_TEMP)·전세온도(JEONSE_TEMP).

주간(매주 월요일) 배치로 region(SEOUL/GYEONGGI)별 산출해 market_index_values에 적재한다.
값은 0~100(50=평년). 실거래 데이터로 계산한 참고용 파생지표이며, 아래 MVP 공식은
데이터가 성숙하면 튜닝을 전제로 한 단순 합성이다.

- MARKET_TEMP: 최근 3개월 vs 직전 3개월의 매매 거래량 모멘텀 + 가격 모멘텀 합성.
  (기획의 '공고 마감 경쟁 20%'는 데이터 성숙 후 추가 — 현재 거래량/가격 50:50)
- JEONSE_TEMP: 전세가율 + 전세 거래량 모멘텀 합성.
"""
from __future__ import annotations

import json
import logging
from dataclasses import dataclass
from datetime import date, timedelta

from ..common.db import get_conn

logger = logging.getLogger(__name__)

# region 코드 → region_code.sido_name
_REGIONS: tuple[tuple[str, str], ...] = (("SEOUL", "서울"), ("GYEONGGI", "경기"))

_WINDOW_DAYS = 90  # 최근/직전 비교 창(3개월)


# ── 순수 점수 헬퍼(테스트 대상) ──────────────────────────────────────────────
def clamp(v: float, lo: float = 0.0, hi: float = 100.0) -> float:
    return max(lo, min(hi, v))


def momentum_score(recent: float, prev: float, scale: float) -> float:
    """비율 모멘텀을 50 기준 점수로. recent==prev → 50, 증가 → >50."""
    if prev <= 0:
        return 50.0
    ratio = recent / prev
    return round(clamp(50 + (ratio - 1) * scale), 2)


def ratio_score(jeonse_ratio: float) -> float:
    """전세가율(전세중위/매매중위)을 온도 점수로. 0.5→50, 0.65→65 (100당 1)."""
    return round(clamp((jeonse_ratio - 0.5) * 100 + 50), 2)


def band_of(value: float) -> str:
    if value < 45:
        return "냉각"
    if value < 55:
        return "안정"
    if value < 70:
        return "온기"
    return "과열"


def last_monday(today: date) -> date:
    """오늘이 속한 주의 월요일(주간 산출 기준 period_start)."""
    return today - timedelta(days=today.weekday())


# ── 집계 ────────────────────────────────────────────────────────────────────
@dataclass
class TradeStats:
    count: int
    median_manwon: float | None


def _trade_stats(conn, sido: str, trade_type: str, start: date, end: date) -> TradeStats:
    """[start, end) 구간 sido의 거래 건수·중위가."""
    row = conn.execute(
        """
        SELECT count(*) AS cnt,
               percentile_cont(0.5) WITHIN GROUP (ORDER BY t.price_manwon) AS median
        FROM real_estate_transactions t
        JOIN region_code rc
          ON rc.sigungu_code = substr(t.bjd_code, 1, 5) AND rc.dong_name IS NULL
        WHERE rc.sido_name = %s
          AND t.cancelled = false
          AND t.trade_type = %s
          AND t.contract_date >= %s AND t.contract_date < %s
        """,
        (sido, trade_type, start, end),
    ).fetchone()
    median = float(row["median"]) if row["median"] is not None else None
    return TradeStats(count=int(row["cnt"]), median_manwon=median)


def compute_market_temp(conn, sido: str, period_start: date) -> tuple[float, str, dict]:
    recent = _trade_stats(conn, sido, "SALE", period_start - timedelta(days=_WINDOW_DAYS), period_start)
    prev = _trade_stats(
        conn, sido, "SALE",
        period_start - timedelta(days=2 * _WINDOW_DAYS),
        period_start - timedelta(days=_WINDOW_DAYS),
    )
    vol = momentum_score(recent.count, prev.count, scale=50)
    price = momentum_score(recent.median_manwon or 0, prev.median_manwon or 0, scale=200)
    value = round(0.5 * vol + 0.5 * price, 2)
    components = {
        "volume_score": vol,
        "price_score": price,
        "recent_count": recent.count,
        "prev_count": prev.count,
        "recent_median": recent.median_manwon,
        "prev_median": prev.median_manwon,
        "weights": {"volume": 0.5, "price": 0.5},
    }
    return value, band_of(value), components


def compute_jeonse_temp(conn, sido: str, period_start: date) -> tuple[float, str, dict]:
    start = period_start - timedelta(days=_WINDOW_DAYS)
    prev_start = period_start - timedelta(days=2 * _WINDOW_DAYS)
    sale = _trade_stats(conn, sido, "SALE", start, period_start)
    jeonse = _trade_stats(conn, sido, "JEONSE", start, period_start)
    jeonse_prev = _trade_stats(conn, sido, "JEONSE", prev_start, start)

    if sale.median_manwon and jeonse.median_manwon:
        jr = jeonse.median_manwon / sale.median_manwon
        rs = ratio_score(jr)
    else:
        jr = None
        rs = 50.0
    vol = momentum_score(jeonse.count, jeonse_prev.count, scale=50)
    value = round(0.5 * rs + 0.5 * vol, 2)
    components = {
        "ratio_score": rs,
        "volume_score": vol,
        "jeonse_ratio": round(jr, 3) if jr is not None else None,
        "jeonse_count": jeonse.count,
        "prev_jeonse_count": jeonse_prev.count,
        "weights": {"ratio": 0.5, "volume": 0.5},
    }
    return value, band_of(value), components


_INDICES = (("MARKET_TEMP", compute_market_temp), ("JEONSE_TEMP", compute_jeonse_temp))


def _upsert(conn, index_code: str, region: str, period_start: date,
            value: float, band: str, components: dict) -> None:
    conn.execute(
        """
        INSERT INTO market_index_values (index_code, region, period_start, value, band, components)
        VALUES (%s, %s, %s, %s, %s, %s)
        ON CONFLICT (index_code, region, period_start)
        DO UPDATE SET value = EXCLUDED.value, band = EXCLUDED.band,
                      components = EXCLUDED.components, computed_at = now()
        """,
        (index_code, region, period_start, value, band, json.dumps(components)),
    )


def run_index_computation(today: date | None = None) -> None:
    """주간 지수 산출 배치. region×지수 조합을 산출해 upsert."""
    period_start = last_monday(today or date.today())
    with get_conn() as conn:
        for region, sido in _REGIONS:
            for index_code, fn in _INDICES:
                value, band, components = fn(conn, sido, period_start)
                _upsert(conn, index_code, region, period_start, value, band, components)
                logger.info("지수 %s/%s %s = %.1f (%s)", index_code, region, period_start, value, band)
        conn.commit()
