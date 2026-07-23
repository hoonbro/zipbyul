"""LH 분양임대 공고 목록·상세·공급정보 어댑터."""

from __future__ import annotations

import json
import logging
import re
from collections import OrderedDict
from dataclasses import dataclass

import httpx

from ..common.db import get_conn
from ..common.regions import active_gu_names, active_sido_names
from ..common.settings import SERVICE_KEY
from ..normalize.announcement import repair_inverted_application_dates, upsert_announcement
from ..normalize.announcement_detail import classify_site_kind, replace_announcement_detail
from .base import BaseAdapter, CollectResult, FailureReason, error_code

logger = logging.getLogger(__name__)


@dataclass
class ChildPayloads:
    detail: object
    supply: object
    attempted_count: int
    succeeded_count: int
    failure_reasons: list[FailureReason]

_LIST_URL = "https://apis.data.go.kr/B552555/lhLeaseNoticeInfo1/lhLeaseNoticeInfo1"
_DETAIL_URL = "https://apis.data.go.kr/B552555/lhLeaseNoticeDtlInfo1/getLeaseNoticeDtlInfo1"
_SUPPLY_URL = "https://apis.data.go.kr/B552555/lhLeaseNoticeSplInfo1/getLeaseNoticeSplInfo1"

_DETAIL_MAP = {
    "행복주택": "HAPPY_HOUSE",
    "국민임대": "NATIONAL_RENTAL",
    "매입임대": "PURCHASE_RENTAL",
    "전세임대": "JEONSE_RENTAL",
    "공공분양": "PUBLIC_SALE",
    "분양주택": "PUBLIC_SALE",
}
_RENTAL_TYPES = {"HAPPY_HOUSE", "NATIONAL_RENTAL", "PURCHASE_RENTAL", "JEONSE_RENTAL"}


def _map_supply(item: dict) -> str | None:
    """지원하는 주택 공고만 명시적으로 매핑한다. 알 수 없는 유형은 노출하지 않는다."""
    detail = (item.get("AIS_TP_CD_NM") or "").strip()
    for name, supply_type in _DETAIL_MAP.items():
        if name in detail:
            return supply_type
    return None


def _presentation_type(supply_type: str) -> str:
    if supply_type in {"HAPPY_HOUSE", "NATIONAL_RENTAL"}:
        return "COMPLEX_RENTAL"
    if supply_type in {"PURCHASE_RENTAL", "JEONSE_RENTAL"}:
        return "SCATTERED_RENTAL"
    return "SALE"


def _recruitment_type(title: str) -> str:
    if "상시" in title:
        return "ROLLING"
    if "추가" in title:
        return "ADDITIONAL"
    if "예비" in title:
        return "WAITLIST"
    return "NEW"


_TARGET_KEYWORDS = OrderedDict([
    ("YOUTH", ("청년", "대학생", "취업준비생", "사회초년생")),
    ("NEWLYWED", ("신혼", "신생아")),
    ("SENIOR", ("고령자",)),
    ("MULTI_CHILD", ("다자녀",)),
    ("HOUSING_BENEFIT", ("주거급여",)),
])


def _target_groups(*texts: str | None) -> list[str]:
    joined = " ".join(t for t in texts if t)
    return [code for code, words in _TARGET_KEYWORDS.items() if any(w in joined for w in words)]


def _response_body(payload: object) -> dict:
    if isinstance(payload, list) and len(payload) > 1 and isinstance(payload[1], dict):
        return payload[1]
    return {}


def _parse_int(value: object) -> int | None:
    text = str(value or "").replace(",", "").strip()
    return int(text) if re.fullmatch(r"-?\d+", text) else None


def _parse_float(value: object) -> float | None:
    text = str(value or "").replace(",", "").strip()
    try:
        return float(text) if text else None
    except ValueError:
        return None


def _iso_date(value: str | None) -> str | None:
    if not value:
        return None
    match = re.search(r"(\d{4})[.-]?(\d{2})[.-]?(\d{2})", value)
    return f"{match[1]}-{match[2]}-{match[3]}" if match else None


def _at_kst(value: str | None, default_time: str = "00:00") -> str | None:
    date = _iso_date(value)
    if date is None:
        return None
    time_match = re.search(r"\b(\d{1,2}:\d{2})\b", value or "")
    time = time_match[1] if time_match else default_time
    return f"{date}T{time}:00+09:00"


def _period(value: str | None) -> tuple[str | None, str | None]:
    if not value:
        return None, None
    parts = re.split(r"\s*[~∼]\s*", value, maxsplit=1)
    start = _at_kst(parts[0])
    end = _at_kst(parts[1], "23:59") if len(parts) > 1 else None
    return start, end


def _schedule_rows(detail: dict) -> list[dict]:
    rows = detail.get("dsSplScdl") or []
    if not rows:
        return []
    row = rows[0]
    application_start, application_end = _period(row.get("ACP_DTTM"))
    application_start = application_start or _at_kst(row.get("SBSC_ACP_ST_DT"))
    application_end = application_end or _at_kst(row.get("SBSC_ACP_CLSG_DT"), "23:59")
    definitions = [
        ("APPLICATION", application_start, application_end, "청약 접수"),
        ("DOCUMENT_RESULT", _at_kst(row.get("PPR_SBM_OPE_ANC_DT")), None, "서류대상자 발표"),
        (
            "DOCUMENT_SUBMIT",
            _at_kst(row.get("PPR_ACP_ST_DT")),
            _at_kst(row.get("PPR_ACP_CLSG_DT"), "23:59"),
            "서류 제출",
        ),
        ("WINNER_ANNOUNCEMENT", _at_kst(row.get("PZWR_ANC_DT")), None, "당첨자 발표"),
        (
            "CONTRACT",
            _at_kst(row.get("CTRT_ST_DT")),
            _at_kst(row.get("CTRT_ED_DT"), "23:59"),
            "계약",
        ),
        (
            "HOUSE_VIEW",
            _at_kst(row.get("HS_VIE_ST_DT")),
            _at_kst(row.get("HS_VIE_ED_DT"), "23:59"),
            "주택 열람",
        ),
    ]
    return [
        {"schedule_type": event, "starts_at": start, "ends_at": end, "label": label}
        for event, start, end, label in definitions
        if start or end
    ]


def _extract_regions(texts: list[str | None], gu_names: tuple[str, ...]) -> list[dict]:
    joined = " ".join(text for text in texts if text)
    found = [gu for gu in gu_names if gu in joined]
    # 긴 명칭을 먼저 찾은 뒤 부분 일치 자치구를 제거한다.
    unique = []
    for gu in found:
        if not any(gu != other and gu in other for other in found) and gu not in unique:
            unique.append(gu)
    return [{"gu_name": gu} for gu in unique]


def _first(row: dict, *keys: str) -> object:
    return next((row.get(key) for key in keys if row.get(key) not in (None, "")), None)


def _dong_from_address(address: str | None) -> str | None:
    if not address:
        return None
    matches = re.findall(r"(?:^|\s)([가-힣0-9]+(?:동|읍|면))(?:\s|$)", address)
    return matches[-1] if matches else None


def _supply_sites(supply: dict, gu_names: tuple[str, ...]) -> list[dict]:
    grouped: OrderedDict[tuple[str, str], dict] = OrderedDict()
    for dataset, rows in supply.items():
        if not dataset.startswith("dsList") or dataset.endswith("Nm") or not isinstance(rows, list):
            continue
        for row in rows:
            if not isinstance(row, dict):
                continue
            name = str(_first(row, "SBD_LGO_NM", "LCC_NM", "HS_NM", "SBD_NM") or "").strip()
            address = str(_first(row, "LGDN_DTL_ADR", "ADR", "HS_ADR") or "").strip()
            if not name and not address:
                continue
            key = (name, address)
            site = grouped.setdefault(key, {
                "name": name or address,
                "address": address or None,
                "gu_name": next((gu for gu in gu_names if gu in f"{name} {address}"), None),
                "dong_name": _dong_from_address(address),
                "offerings": [],
            })
            deposit = _parse_int(_first(row, "LS_GMY", "LS_DPST"))
            rent = _parse_int(_first(row, "RFE", "MM_RFE"))
            terms = None
            if deposit is None or rent is None:
                raw_terms = [str(v) for v in (_first(row, "LS_GMY", "LS_DPST"), _first(row, "RFE", "MM_RFE")) if v]
                terms = " · ".join(raw_terms) or None
            house_type = _first(row, "HTY_NNA", "HTY_NM", "HS_TY_NM")
            site["offerings"].append({
                "target_group": (_target_groups(str(house_type))[0] if _target_groups(str(house_type)) else None),
                "house_type": str(house_type) if house_type is not None else None,
                "area_m2": _parse_float(_first(row, "DDO_AR", "EXCLUSE_AR", "AR")),
                "total_count": _parse_int(_first(row, "HSH_CNT", "TOT_HSH_CNT")),
                "supply_count": _parse_int(_first(row, "NOW_HSH_CNT", "SPL_HSH_CNT")),
                "waitlist_count": _parse_int(_first(row, "RCR_HSH_CNT", "PRE_RCR_HSH_CNT")),
                "deposit_min_won": deposit,
                "deposit_max_won": deposit,
                "monthly_rent_min_won": rent,
                "monthly_rent_max_won": rent,
                "terms_text": terms,
            })
    return list(grouped.values())


def _merge_detail_sites(sites: list[dict], detail: dict, gu_names: tuple[str, ...]) -> list[dict]:
    """상세 API의 단지 주소를 공급 API의 주택형 행과 단지명으로 결합한다."""
    by_name = {site.get("name"): site for site in sites if site.get("name")}
    for row in detail.get("dsSbd") or []:
        name = str(row.get("LCC_NT_NM") or "").strip()
        address = " ".join(
            str(row.get(key) or "").strip() for key in ("LGDN_ADR", "LGDN_DTL_ADR")
        ).strip()
        site = by_name.get(name)
        if site is None:
            site = {
                "name": name or address,
                "address": address or None,
                "dong_name": _dong_from_address(address),
                "offerings": [],
            }
            sites.append(site)
            if name:
                by_name[name] = site
        elif address:
            site["address"] = address
            site["dong_name"] = _dong_from_address(address)
        # LH가 dsSbd(단지 상세)에 별도로 등록한 실체이므로 사이트 판정에서 COMPLEX 근거로 쓴다.
        site["_from_dsSbd"] = True
        site["gu_name"] = next(
            (gu for gu in gu_names if gu in f"{site.get('name', '')} {site.get('address', '')}"),
            site.get("gu_name"),
        )
    for site in sites:
        site["site_kind"] = classify_site_kind(
            len(site.get("offerings", [])), site.pop("_from_dsSbd", False)
        )
    return sites


def _attachments(detail: dict) -> list[dict]:
    return [
        {
            "file_type": row.get("SL_PAN_AHFL_DS_CD_NM"),
            "file_name": row.get("CMN_AHFL_NM"),
            "file_url": row.get("AHFL_URL"),
        }
        for row in (detail.get("dsAhflInfo") or []) + (detail.get("dsSbdAhfl") or [])
        if row.get("CMN_AHFL_NM") and row.get("AHFL_URL")
    ]


def _detail_fields(item: dict, detail_payload: object, supply_payload: object, gu_names: tuple[str, ...]) -> dict:
    detail = _response_body(detail_payload)
    supply = _response_body(supply_payload)
    schedule_source = (detail.get("dsSplScdl") or [{}])[0]
    etc = (detail.get("dsEtcInfo") or [{}])[0]
    supply_type = _map_supply(item) or ""
    sites = _merge_detail_sites(_supply_sites(supply, gu_names), detail, gu_names)
    # 단지(COMPLEX)/개별 물건(PROPERTY) 판정은 사이트별 데이터로 하되(classify_site_kind),
    # 공고 전체의 presentation_type은 임대 유형(_RENTAL_TYPES)에서만 사이트 판정 결과로
    # 파생한다 — 공공분양/분양주택은 같은 그룹핑 코드를 거쳐도 항상 SALE로 남아야 한다.
    # 상세 조회가 비어 sites가 하나도 없는 예외 상황은 기존 프로그램 유형 기본값으로 폴백한다.
    if supply_type in _RENTAL_TYPES and sites:
        presentation = "COMPLEX_RENTAL" if any(s["site_kind"] == "COMPLEX" for s in sites) else "SCATTERED_RENTAL"
    else:
        presentation = _presentation_type(supply_type)
    region_text = etc.get("ARAG_RCR_HSH_CTS")
    regions = _extract_regions(
        [region_text, item.get("PAN_NM"), *(site.get("address") for site in sites)],
        gu_names,
    )
    schedules = _schedule_rows(detail)
    targets = _target_groups(
        item.get("PAN_NM"),
        *(offering.get("house_type") for site in sites for offering in site["offerings"]),
    )
    apply_start = _iso_date(schedule_source.get("SBSC_ACP_ST_DT")) or _iso_date(
        item.get("PAN_NT_ST_DT")
    )
    apply_end = _iso_date(schedule_source.get("SBSC_ACP_CLSG_DT")) or _iso_date(
        item.get("CLSG_DT")
    )
    # LH 목록의 PAN_NT_ST_DT가 실제 접수 시작일이 아닌 게시 노출 시작일로 내려오는 경우가 있다.
    # 종료일보다 늦으면 잘못된 APPLICATION_START 이벤트를 만들지 않도록 시작일만 버린다.
    if apply_start and apply_end and apply_start > apply_end:
        apply_start = None
    return {
        "presentation_type": presentation,
        "recruitment_type": _recruitment_type(item.get("PAN_NM") or ""),
        "target_groups": targets,
        "published_date": _iso_date(item.get("PAN_DT")),
        "notice_status": item.get("PAN_SS"),
        "regions": regions,
        "schedules": schedules,
        "sites": sites,
        "attachments": _attachments(detail),
        "apply_start": apply_start,
        "apply_end": apply_end,
        "winner_date": _iso_date(schedule_source.get("PZWR_ANC_DT")),
        "contract_date": _iso_date(schedule_source.get("CTRT_ST_DT")),
        "summary": {
            key: value
            for key, value in {
                "지역": item.get("CNP_CD_NM"),
                "유형": item.get("AIS_TP_CD_NM"),
                "상태": item.get("PAN_SS"),
                "공고일": item.get("PAN_DT"),
                "모집지역": region_text,
                "임대조건": etc.get("LSC_CTS"),
                "임대기간": etc.get("LSTR_CTS"),
                "주의사항": etc.get("CAU_FCTS") or etc.get("ETC_CTS2"),
            }.items()
            if value
        },
    }


class LhNoticeAdapter(BaseAdapter):
    source_code = "LH_NOTICE"

    def run(self) -> int:
        repaired = repair_inverted_application_dates(self.source_code)
        if repaired:
            logger.warning("[%s] 역전된 접수 일정 %d건 보정", self.source_code, repaired)
        items, raw_pages, total_items = self._fetch_in_scope()
        with get_conn() as conn:
            for payload in raw_pages:
                self.save_raw(conn, payload)

        gu_names = active_gu_names()
        count = 0
        child_attempted = 0
        child_succeeded = 0
        child_failures = []
        for item in items:
            is_new, child = self._process_item(item, gu_names)
            child_attempted += child.attempted_count
            child_succeeded += child.succeeded_count
            child_failures.extend(child.failure_reasons)
            if is_new:
                count += 1

        logger.info("[%s] 지원 주택공고 %d건 (신규 %d)", self.source_code, len(items), count)
        result = CollectResult.build(
            attempted_count=1 + child_attempted,
            fetched_count=total_items,
            succeeded_count=1 + child_succeeded,
            failed_count=len(child_failures),
            new_count=count,
            excluded_count=max(total_items - len(items), 0),
            failure_reasons=child_failures,
        )
        self.record_collect_result(result)
        return count

    def _process_item(self, item: dict, gu_names: tuple[str, ...]) -> tuple[bool, ChildPayloads]:
        child = self._fetch_child_payloads(item)
        fields = _detail_fields(item, child.detail, child.supply, gu_names)
        regions = fields["regions"]
        is_new = upsert_announcement(
            source_code=self.source_code,
            source_ref_id=item["PAN_ID"],
            pblanc_no=item.get("PAN_ID"),
            title=item.get("PAN_NM", ""),
            supply_type=_map_supply(item),
            gu_name=regions[0]["gu_name"] if regions else None,
            bjd_code=None,
            apply_start=fields["apply_start"],
            apply_end=fields["apply_end"],
            winner_date=fields["winner_date"],
            contract_date=fields["contract_date"],
            source_url=item.get("DTL_URL"),
            summary_json=fields["summary"],
            emitter=self.emit_event,
        )
        if not child.failure_reasons:
            replace_announcement_detail(
                self.source_code,
                item["PAN_ID"],
                presentation_type=fields["presentation_type"],
                recruitment_type=fields["recruitment_type"],
                target_groups=fields["target_groups"],
                published_date=fields["published_date"],
                notice_status=fields["notice_status"],
                regions=regions,
                schedules=fields["schedules"],
                sites=fields["sites"],
                attachments=fields["attachments"],
            )
        with get_conn() as conn:
            self.save_raw(conn, {
                "detail": child.detail,
                "supply": child.supply,
                "childFetchSucceeded": not child.failure_reasons,
            })
        return is_new, child

    def _params(self, item: dict) -> dict:
        return {
            "serviceKey": SERVICE_KEY,
            "SPL_INF_TP_CD": item.get("SPL_INF_TP_CD"),
            "CCR_CNNT_SYS_DS_CD": item.get("CCR_CNNT_SYS_DS_CD"),
            "PAN_ID": item.get("PAN_ID"),
            "UPP_AIS_TP_CD": item.get("UPP_AIS_TP_CD"),
            "AIS_TP_CD": item.get("AIS_TP_CD"),
        }

    def _fetch_child_payloads(self, item: dict) -> ChildPayloads:
        if _map_supply(item) not in _RENTAL_TYPES:
            return ChildPayloads([], [], 0, 0, [])
        payloads = {"detail": [], "supply": []}
        succeeded = 0
        reasons = []
        for name, url in (("detail", _DETAIL_URL), ("supply", _SUPPLY_URL)):
            try:
                response = self.client.get(url, params=self._params(item), timeout=30)
                response.raise_for_status()
                payloads[name] = self._decode(response)
                succeeded += 1
            except (httpx.HTTPError, ValueError) as exc:
                code = error_code(exc)
                logger.warning(
                    "LH child 수집 실패 PAN_ID=%s endpoint=%s error_code=%s",
                    item.get("PAN_ID"), name, code,
                )
                reasons.append(FailureReason(
                    self.source_code,
                    f"LH_{name.upper()}:{item.get('PAN_ID')}",
                    item.get("CNP_CD_NM"),
                    None,
                    code,
                ))
        return ChildPayloads(payloads["detail"], payloads["supply"], 2, succeeded, reasons)

    @staticmethod
    def _decode(response: httpx.Response) -> object:
        try:
            return json.loads(response.content.decode("utf-8"))
        except UnicodeDecodeError:
            return json.loads(response.content.decode("cp949"))

    def _fetch_in_scope(self) -> tuple[list[dict], list[dict], int]:
        """활성 시·도의 지원 주택 유형만 수집한다. 전체 페이지를 순회한다."""
        scoped, raw_pages, page, page_size, total_items = [], [], 1, 100, 0
        while True:
            response = self.client.get(
                _LIST_URL,
                params={"serviceKey": SERVICE_KEY, "PG_SZ": page_size, "PAGE": page},
                timeout=30,
            )
            response.raise_for_status()
            data = self._decode(response)
            raw_pages.append(data)
            batch = data[1].get("dsList", []) if isinstance(data, list) and len(data) > 1 else []
            total = int(batch[0].get("ALL_CNT", 0)) if batch else 0
            total_items += len(batch)
            scoped.extend(
                item
                for item in batch
                if _map_supply(item) is not None
                and any(sido in (item.get("CNP_CD_NM") or "") for sido in active_sido_names())
            )
            if page * page_size >= total:
                break
            page += 1
        return scoped, raw_pages, total_items
