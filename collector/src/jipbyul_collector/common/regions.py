"""수집 대상 지역 로딩 — region_code 테이블 기반(V21 멀티지역: 서울+경기)."""
from functools import lru_cache

from .db import get_conn

# 국토부 실거래 API가 시 단위 LAWD_CD로 0건만 주는 지역 — 일반구가 신설·부활한 곳이다.
# 수집만 구 코드로 나누고 집별 지역 모델(gu_name·bjd_code)은 시 단위를 유지한다.
# 청약홈 공급위치 주소의 82.5%가 구를 표기하지 않아, gu_name까지 구 단위로 쪼개면
# 공고 주소의 자치구 해석이 깨진다.
_COLLECTION_SUBDIVISIONS = {
    "41190": ("41192", "41194", "41196"),           # 부천시 원미·소사·오정구
    "41590": ("41591", "41593", "41595", "41597"),  # 화성시 병점·효행·만세·동탄구
}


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
def collection_sigungu() -> dict[str, str]:
    """실거래 수집용 LAWD_CD 5자리 → gu_name. 세분 수집이 필요한 시는 구 코드로 펼친다."""
    expanded: dict[str, str] = {}
    for code, gu_name in active_sigungu().items():
        for collect_code in _COLLECTION_SUBDIVISIONS.get(code, (code,)):
            expanded[collect_code] = gu_name
    return expanded


@lru_cache(maxsize=1)
def _collection_parent() -> dict[str, str]:
    return {sub: parent
            for parent, subs in _COLLECTION_SUBDIVISIONS.items()
            for sub in subs}


def region_bjd_code(collect_code: str) -> str:
    """수집 LAWD_CD → region_code에 실제로 존재하는 10자리 bjd_code.

    거래·snapshot의 bjd_code는 region_code에 FK가 걸려 있다. 구 코드로 수집한 건도
    시 단위 코드로 되돌려야 FK가 성립하고 gu_name과도 일관된다.
    """
    return _collection_parent().get(collect_code, collect_code) + "00000"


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


@lru_cache(maxsize=1)
def active_dong_index() -> dict[str, tuple[tuple[str, str], ...]]:
    """gu_name → ((dong_name, bjd_code), ...) 사전. 주소 최장일치용으로 긴 이름 우선.

    '인현동2가'처럼 '인현동'을 접두로 갖는 법정동이 있으므로 반드시 긴 이름부터 본다.
    """
    with get_conn() as conn:
        rows = conn.execute(
            "SELECT gu_name, dong_name, bjd_code FROM region_code"
            " WHERE dong_name IS NOT NULL AND is_active"
            " ORDER BY gu_name, char_length(dong_name) DESC, dong_name"
        ).fetchall()
    index: dict[str, list[tuple[str, str]]] = {}
    for row in rows:
        index.setdefault(row["gu_name"], []).append((row["dong_name"], row["bjd_code"]))
    return {gu: tuple(dongs) for gu, dongs in index.items()}
