"""청약홈 APT 분양정보 + 무순위·잔여세대 어댑터 (실시간 ApplyhomeInfoDetailSvc).

서비스: 한국부동산원_청약홈 분양정보 조회 서비스 (data.go.kr 15098547).
정적 uddi 파일(15101046/15128105)은 업로드 시점 스냅샷이라 신규 공고가
갱신되지 않아, 실제 청약홈 DB와 연동된 실시간 REST 엔드포인트로 전환.
"""
import logging
import re

import httpx

from ..common.db import get_conn
from ..common.regions import active_dong_index, active_gu_names, active_sido_names
from ..common.settings import SERVICE_KEY
from ..normalize.announcement import upsert_announcement
from ..normalize.announcement_unit import upsert_units
from ..normalize.complex_registry import normalize_complex_name
from ..normalize.phase1_identity import upsert_applyhome_project_candidate
from .base import BaseAdapter

logger = logging.getLogger(__name__)

# supply_type 매핑 (주택구분명/상세구분명 → contracts/enums.yaml supply_type)
_SUPPLY_TYPE_MAP = {
    "APT":          "PRIVATE_SALE",
    "민영":         "PRIVATE_SALE",
    "공공분양":     "PUBLIC_SALE",
    "공공":         "PUBLIC_SALE",
    "오피스텔":     "OFFICETEL",
    "도시형":       "OFFICETEL",
    "신혼희망타운": "PUBLIC_SALE",
    "국민임대":     "NATIONAL_RENTAL",   # '국민'보다 먼저: 부분일치 우선순위 유지
    "국민":         "PUBLIC_SALE",       # 국민주택(공공분양·신혼희망타운) HOUSE_DTL_SECD_NM
    "행복주택":     "HAPPY_HOUSE",
    "무순위":       "UNRANKED",
    "잔여세대":     "UNRANKED",
    "불법행위":     "UNRANKED",
}

# 실시간 ApplyhomeInfoDetailSvc 엔드포인트
_BASE             = "https://api.odcloud.kr/api/ApplyhomeInfoDetailSvc/v1"
_APT_URL          = f"{_BASE}/getAPTLttotPblancDetail"
_UNRANKED_URL     = f"{_BASE}/getRemndrLttotPblancDetail"
# 공공지원민간임대(청년안심주택 포함) — 같은 서비스(15098547)·같은 서비스키
_PBLPVTRENT_URL   = f"{_BASE}/getPblPvtRentLttotPblancDetail"
# 주택형별 분양가(안전마진 §2-2). 헤더와 같은 서비스(15098547), 같은 서비스키.
_APT_MDL_URL      = f"{_BASE}/getAPTLttotPblancMdl"
_UNRANKED_MDL_URL = f"{_BASE}/getRemndrLttotPblancMdl"

# 청약홈 ApplyhomeInfoDetailSvc 주택형별(Mdl) 표준 필드. 안전마진 §3·§8.
# 분양가 LTTOT_TOP_AMOUNT(분양최고금액)는 이 API에서 만원 단위 → 그대로 적재.
# 첫 라이브 실행 때 키만 sanity-check(틀려도 NULL→'산출 불가'로 비활성).
_MDL_FIELDS = {
    "pblanc_no":            "PBLANC_NO",
    "house_type":           "HOUSE_TY",         # 주택형 (예: 059.9500A) — 전용면적 내장
    "supply_count":         "SUPLY_HSHLDCO",     # 공급세대수
    "supply_amount_manwon": "LTTOT_TOP_AMOUNT",  # 분양최고금액(만원)
}
# 주의: SUPLY_AR은 전용이 아니라 '공급면적'이라 매칭에 부적합 → area_m2는 HOUSE_TY에서 전용 파싱.


def _in_scope(item: dict) -> bool:
    """공급지역명에 활성 시/도(서울·경기) 포함 여부 (다지역 공고 '경기,서울,인천' 포함)."""
    area = item.get("SUBSCRPT_AREA_CODE_NM") or ""
    return any(sido in area for sido in active_sido_names())


def _map_supply(raw_name: str | None) -> str:
    if not raw_name:
        return "PRIVATE_SALE"
    for k, v in _SUPPLY_TYPE_MAP.items():
        if k in raw_name:
            return v
    return "PRIVATE_SALE"


def _fetch_all_pages(client: httpx.Client, url: str, extra: dict) -> tuple[list[dict], list[dict]]:
    items, raw_pages, page, per_page = [], [], 1, 1000
    while True:
        r = client.get(url, params={
            "serviceKey": SERVICE_KEY,
            "page":       page,
            "perPage":    per_page,
            "returnType": "json",
            **extra,
        }, timeout=30)
        r.raise_for_status()
        d = r.json()
        raw_pages.append(d)
        batch = d.get("data", [])
        items.extend(batch)
        if len(batch) < per_page:
            break
        page += 1
    return items, raw_pages


class ApplyhomeAptAdapter(BaseAdapter):
    source_code = "APPLYHOME_APT"

    def run(self) -> int:
        items, raw_pages = _fetch_all_pages(self.client, _APT_URL, {})
        with get_conn() as conn:
            for payload in raw_pages:
                self.save_raw(conn, payload)
        scoped_items = [i for i in items if _in_scope(i)]
        count = 0
        for item in scoped_items:
            gu_name = _gu_from_addr(item.get("HSSPLY_ADRES", ""), active_gu_names())
            dong_name, bjd_code = _legal_dong_from_addr(item.get("HSSPLY_ADRES"), gu_name)
            is_new = upsert_announcement(
                source_code   = self.source_code,
                source_ref_id = item["PBLANC_NO"],
                pblanc_no     = item.get("PBLANC_NO"),
                title         = item.get("HOUSE_NM", ""),
                supply_type   = _map_supply(item.get("HOUSE_DTL_SECD_NM")
                                            or item.get("HOUSE_SECD_NM")),
                gu_name       = gu_name,
                bjd_code      = bjd_code,
                dong_name     = dong_name,
                complex_norm  = _complex_norm(item.get("HOUSE_NM")),
                apply_start   = item.get("RCEPT_BGNDE"),
                apply_end     = item.get("RCEPT_ENDDE"),
                winner_date   = item.get("PRZWNER_PRESNATN_DE"),
                contract_date = item.get("CNTRCT_CNCLS_BGNDE"),
                source_url    = item.get("PBLANC_URL"),
                summary_json  = {
                    "공급규모":  item.get("TOT_SUPLY_HSHLDCO"),
                    "입주예정월": item.get("MVN_PREARNGE_YM"),
                    "사업주체":  item.get("BSNS_MBY_NM"),
                    "시공사":    item.get("CNSTRCT_ENTRPS_NM"),
                },
                emitter       = self.emit_event,
                price_cap_yn  = _price_cap(item),
            )
            if is_new:
                count += 1
            upsert_applyhome_project_candidate(
                source_code=self.source_code,
                source_ref_id=str(item["PBLANC_NO"]),
                house_manage_no=item.get("HOUSE_MANAGE_NO"),
                pblanc_no=item.get("PBLANC_NO"),
                title=item.get("HOUSE_NM"),
                gu_name=gu_name,
                address=item.get("HSSPLY_ADRES"),
                planned_move_in=item.get("MVN_PREARNGE_YM"),
            )

        scoped_pnos = {str(i["PBLANC_NO"]) for i in scoped_items}
        unit_count = _collect_units(self.client, _APT_MDL_URL, self.source_code, scoped_pnos)
        logger.info("[%s] 대상지역 %d/%d건 upsert (신규 %d), 주택형 %d건",
                    self.source_code, len(scoped_items), len(items), count, unit_count)
        self.record_collect_stats(len(items), count, len(items) - len(scoped_items))
        return count


class ApplyhomeUnrankedAdapter(BaseAdapter):
    source_code = "APPLYHOME_UNRANKED"

    def run(self) -> int:
        items, raw_pages = _fetch_all_pages(self.client, _UNRANKED_URL, {})
        with get_conn() as conn:
            for payload in raw_pages:
                self.save_raw(conn, payload)
        scoped_items = [i for i in items if _in_scope(i)]
        count = 0
        for item in scoped_items:
            gu_name = _gu_from_addr(item.get("HSSPLY_ADRES", ""), active_gu_names())
            dong_name, bjd_code = _legal_dong_from_addr(item.get("HSSPLY_ADRES"), gu_name)
            is_new = upsert_announcement(
                source_code   = self.source_code,
                source_ref_id = item["PBLANC_NO"],
                pblanc_no     = item.get("PBLANC_NO"),
                title         = item.get("HOUSE_NM", ""),
                supply_type   = _map_supply(item.get("HOUSE_SECD_NM")),
                gu_name       = gu_name,
                bjd_code      = bjd_code,
                dong_name     = dong_name,
                complex_norm  = _complex_norm(item.get("HOUSE_NM")),
                apply_start   = item.get("SUBSCRPT_RCEPT_BGNDE") or item.get("GNRL_RCEPT_BGNDE"),
                apply_end     = item.get("SUBSCRPT_RCEPT_ENDDE") or item.get("GNRL_RCEPT_ENDDE"),
                winner_date   = item.get("PRZWNER_PRESNATN_DE"),
                contract_date = item.get("CNTRCT_CNCLS_BGNDE"),
                source_url    = item.get("PBLANC_URL"),
                summary_json  = _unranked_summary(item),
                emitter       = self.emit_event,
                price_cap_yn  = _price_cap(item),
            )
            if is_new:
                count += 1
            upsert_applyhome_project_candidate(
                source_code=self.source_code,
                source_ref_id=str(item["PBLANC_NO"]),
                house_manage_no=item.get("HOUSE_MANAGE_NO"),
                pblanc_no=item.get("PBLANC_NO"),
                title=item.get("HOUSE_NM"),
                gu_name=gu_name,
                address=item.get("HSSPLY_ADRES"),
                planned_move_in=item.get("MVN_PREARNGE_YM"),
            )

        scoped_pnos = {str(i["PBLANC_NO"]) for i in scoped_items}
        unit_count = _collect_units(self.client, _UNRANKED_MDL_URL, self.source_code, scoped_pnos)
        logger.info("[%s] 대상지역 %d/%d건 (신규 %d), 주택형 %d건",
                    self.source_code, len(scoped_items), len(items), count, unit_count)
        self.record_collect_stats(len(items), count, len(items) - len(scoped_items))
        return count


def _is_youth_safe_house(item: dict) -> bool:
    evidence = " ".join(str(item.get(key) or "") for key in (
        "HOUSE_NM", "BSNS_MBY_NM", "HSSPLY_ADRES", "ETC_HSHLDCO",
    ))
    return any(keyword in evidence for keyword in ("청년안심주택", "역세권청년주택"))


def _pblpvtrent_fields(item: dict, gu_names: tuple[str, ...]) -> dict | None:
    """공공지원민간임대 한 행 → upsert_announcement 인자(dict). 순수 함수(테스트용).

    명시적인 청년안심주택/역세권청년주택 근거가 있는 행만 매핑한다.
    일반 공공지원민간임대는 별도 supply type 계약 전까지 정규화하지 않는다.
    """
    if not _is_youth_safe_house(item):
        return None
    return {
        "source_ref_id": item["PBLANC_NO"],
        "pblanc_no":     item.get("PBLANC_NO"),
        "title":         item.get("HOUSE_NM", ""),
        "supply_type":   "YOUTH_SAFE_HOUSE",
        "gu_name":       _gu_from_addr(item.get("HSSPLY_ADRES", ""), gu_names),
        "dong_name":     _dong_from_addr(item.get("HSSPLY_ADRES")),
        "complex_norm":  _complex_norm(item.get("HOUSE_NM")),
        "apply_start":   item.get("SUBSCRPT_RCEPT_BGNDE"),
        "apply_end":     item.get("SUBSCRPT_RCEPT_ENDDE"),
        "winner_date":   item.get("PRZWNER_PRESNATN_DE"),
        "contract_date": item.get("CNTRCT_CNCLS_BGNDE"),
        "source_url":    item.get("PBLANC_URL"),
        "summary_json":  {
            "공급규모":   item.get("TOT_SUPLY_HSHLDCO"),
            "모집공고일": item.get("RCRIT_PBLANC_DE"),
            "사업주체":   item.get("BSNS_MBY_NM"),
        },
    }


class ApplyhomePblPvtRentAdapter(BaseAdapter):
    """청약홈 공공지원민간임대(청년안심주택 포함) — getPblPvtRentLttotPblancDetail.

    장기전세는 청약홈에 없어(SH 자체 시스템) 수기 큐로만 입력된다.
    """
    source_code = "APPLYHOME_PBLPVTRENT"

    def run(self) -> int:
        items, raw_pages = _fetch_all_pages(self.client, _PBLPVTRENT_URL, {})
        with get_conn() as conn:
            for payload in raw_pages:
                self.save_raw(conn, payload)
        scoped_items = [i for i in items if _in_scope(i)]
        gu_names = active_gu_names()
        classified_items = [
            (item, fields)
            for item in scoped_items
            if (fields := _pblpvtrent_fields(item, gu_names)) is not None
        ]
        count = 0
        for item, fields in classified_items:
            dong_name, bjd_code = _legal_dong_from_addr(
                item.get("HSSPLY_ADRES"), fields["gu_name"])
            fields["dong_name"] = dong_name
            is_new = upsert_announcement(
                source_code = self.source_code,
                bjd_code    = bjd_code,
                emitter     = self.emit_event,
                **fields,
            )
            if is_new:
                count += 1
        excluded = len(items) - len(classified_items)
        logger.info("[%s] 대상지역 %d/%d건, 분류 제외 %d건 (신규 %d)",
                    self.source_code, len(scoped_items), len(items), excluded, count)
        self.record_collect_stats(len(items), count, excluded)
        return count


# ── helpers ───────────────────────────────────────────────────────────────────
def _unranked_summary(item: dict) -> dict:
    """무순위 차수의 project review 근거. HOUSE_MANAGE_NO는 stable key로 쓰지 않는다."""
    return {
        "공급위치": item.get("HSSPLY_ADRES"),
        "총공급세대수": item.get("TOT_SUPLY_HSHLDCO"),
        "입주예정월": item.get("MVN_PREARNGE_YM"),
        "사업주체": item.get("BSNS_MBY_NM"),
    }


def _gu_from_addr(addr: str, gu_names: tuple[str, ...]) -> str | None:
    """주소에서 gu_name 추출. gu_names는 긴 이름 우선 정렬(active_gu_names())."""
    for gu in gu_names:
        if gu in addr:
            return gu
    return None


def _dong_from_addr(addr: str | None) -> str | None:
    """주소에서 법정동명 파싱 (실거래 dong_name과 동일 텍스트로 매칭). 첫 'OO동'.

    (?!구): 강동구·성동구처럼 어간이 '동'으로 끝나는 자치구명이 법정동보다 앞서 나오므로,
    뒤에 '구'가 붙는 토큰(강동구→강동)은 건너뛰고 실제 법정동을 잡는다.
    """
    if not addr:
        return None
    m = re.search(r"([가-힣]+동)(?!구)", addr)
    return m.group(1) if m else None


def _legal_dong_from_addr(addr: str | None, gu: str | None) -> tuple[str | None, str | None]:
    """공급위치 주소 → (법정동명, bjd_code). region_code 사전 최장일치.

    원천 주소는 지번('강남구 자곡동347-5')·도로명('강서구 화곡로 305(화곡동)')·전각 공백이
    섞여 있어 정규식만으로는 안정적이지 않다. 자치구의 법정동 목록을 사전으로 두고
    긴 이름부터 부분일치시켜 '인현동2가'가 '인현동'에 먼저 걸리는 것을 막는다.
    직접 일치가 없으면 '신정3동'처럼 행정동이 적힌 경우로 보고 숫자를 지워 한 번 더 찾는다.
    사전에 없으면 bjd_code는 None이고 호출부는 자치구 단위로 폴백한다.

    경기 읍면 지역의 법정리는 '진접읍 연평리'처럼 이름 안에 공백이 있다. 주소는 공백을
    지우고 비교하므로 사전 이름의 공백도 지워서 맞춘다. 반환값은 실거래 dong_name과
    같아야 하므로 공백을 지우지 않은 원래 표기를 돌려준다.
    """
    if not addr or not gu:
        return _dong_from_addr(addr), None
    packed = re.sub(r"[\s　]", "", addr).replace("（", "(").replace("）", ")")
    # 자치구명 뒤부터 본다 — '강동구'의 '강동'이 법정동으로 오인되는 것을 막는다.
    head = packed.find(gu)
    tail = packed[head + len(gu):] if head >= 0 else packed
    candidates = active_dong_index().get(gu, ())
    for text in (tail, re.sub(r"([가-힣]+)[0-9]+동", r"\1동", tail)):
        for dong_name, bjd_code in candidates:
            if re.sub(r"\s", "", dong_name) in text:
                return dong_name, bjd_code
    return _dong_from_addr(addr), None


def _complex_norm(name: str | None) -> str | None:
    """단지명 정규화 — 공백·괄호·숫자·'차' 제거. V10 함수형 인덱스 규칙과 동일."""
    return normalize_complex_name(name)


def _price_cap(item: dict) -> bool | None:
    """헤더 분양가상한제 적용여부 → bool. 영문 PARCPRC_ULS_AT / 한글 '분양가상한제' 둘 다 허용."""
    for key in ("PARCPRC_ULS_AT", "분양가상한제"):
        v = item.get(key)
        if v is not None:
            return str(v).strip().upper().startswith("Y")
    return None


def _to_num(v) -> float | None:
    if v in (None, ""):
        return None
    try:
        return float(str(v).replace(",", ""))
    except ValueError:
        return None


def _to_int(v) -> int | None:
    n = _to_num(v)
    return int(n) if n is not None else None


def _area_from_house_type(house_type: str | None) -> float | None:
    """주택형 코드(예: 059.9500A)에서 전용면적 파싱. SUPLY_AR은 공급면적이라 매칭에 부적합."""
    if not house_type:
        return None
    m = re.match(r"\d+\.?\d*", house_type.strip())
    return float(m.group()) if m else None


def _map_mdl_unit(row: dict) -> dict:
    """청약홈 Mdl 한 행 → announcement_unit 내부 dict. 키는 _MDL_FIELDS로 격리."""
    f = _MDL_FIELDS
    return {
        "house_type":           row.get(f["house_type"]),
        "area_m2":              _area_from_house_type(row.get(f["house_type"])),
        "supply_count":         _to_int(row.get(f["supply_count"])),
        "supply_amount_manwon": _to_int(row.get(f["supply_amount_manwon"])),
    }


def _collect_units(client: httpx.Client, mdl_url: str, source_code: str,
                   valid_pblanc_nos: set[str]) -> int:
    """Mdl 응답을 공고번호로 묶어 announcement_unit upsert. 서울 공고만 적재."""
    rows, _ = _fetch_all_pages(client, mdl_url, {})
    by_pblanc: dict[str, list[dict]] = {}
    for r in rows:
        pno = r.get(_MDL_FIELDS["pblanc_no"])
        if pno is None:
            continue
        by_pblanc.setdefault(str(pno), []).append(r)

    total = 0
    for pno, raws in by_pblanc.items():
        if pno not in valid_pblanc_nos:
            continue
        total += upsert_units(source_code, pno, [_map_mdl_unit(r) for r in raws])
    return total
