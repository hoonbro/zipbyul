"""수집 대상 지역 로딩 — region_code 테이블 기반(V21 멀티지역: 서울+경기)."""
from functools import lru_cache

from .db import get_conn


@lru_cache(maxsize=1)
def active_sigungu() -> dict[str, str]:
    """활성 구 레벨 지역: LAWD_CD 5자리 → gu_name."""
    with get_conn() as conn:
        rows = conn.execute(
            "SELECT sigungu_code, gu_name FROM region_code"
            " WHERE dong_name IS NULL AND is_active ORDER BY sigungu_code"
        ).fetchall()
    return {r["sigungu_code"]: r["gu_name"] for r in rows}


@lru_cache(maxsize=1)
def active_sido_names() -> tuple[str, ...]:
    """활성 시/도명('서울', '경기'). 공고 지역 텍스트 필터용."""
    with get_conn() as conn:
        rows = conn.execute(
            "SELECT DISTINCT sido_name FROM region_code WHERE is_active"
        ).fetchall()
    return tuple(r["sido_name"] for r in rows)


@lru_cache(maxsize=1)
def active_gu_names() -> tuple[str, ...]:
    """주소 매칭용 gu_name 목록. 긴 이름 우선(부분 문자열 오매칭 방지)."""
    return tuple(sorted(active_sigungu().values(), key=len, reverse=True))
