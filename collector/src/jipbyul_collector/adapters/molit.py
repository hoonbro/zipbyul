"""국토부 실거래가 어댑터 — 아파트/연립다세대/오피스텔 × 매매/전월세."""
import logging
import xml.etree.ElementTree as ET
from collections import Counter
from datetime import date
from itertools import product

from ..common.db import get_conn
from ..common.regions import collection_sigungu, region_bjd_code
from ..common.settings import SERVICE_KEY
from ..normalize.transaction import transaction_fingerprint, upsert_transaction
from .base import BaseAdapter, CollectResult, FailureReason, error_code

logger = logging.getLogger(__name__)

# 주택유형 → (source_code_suffix, URL, trade_type, XML 단지명 태그)
_APIS = {
    "APT_SALE":     ("RTMSDataSvcAptTradeDev",      "getRTMSDataSvcAptTradeDev",  "SALE",    "aptNm",     "11680"),
    "APT_RENT":     ("RTMSDataSvcAptRent",           "getRTMSDataSvcAptRent",      "JEONSE",  "aptNm",     None),
    "VILLA_SALE":   ("RTMSDataSvcRHTrade",           "getRTMSDataSvcRHTrade",      "SALE",    "연립다세대", None),
    "VILLA_RENT":   ("RTMSDataSvcRHRent",            "getRTMSDataSvcRHRent",       "JEONSE",  "연립다세대", None),
    "OFFICETEL_SALE":("RTMSDataSvcOffiTrade",        "getRTMSDataSvcOffiTrade",    "SALE",    "단지",      None),
    "OFFICETEL_RENT":("RTMSDataSvcOffiRent",         "getRTMSDataSvcOffiRent",     "JEONSE",  "단지",      None),
}

_BASE = "https://apis.data.go.kr/1613000"


def _recent_months(n: int = 3) -> list[str]:
    today = date.today()
    months = []
    y, m = today.year, today.month
    for _ in range(n):
        months.append(f"{y}{m:02d}")
        m -= 1
        if m == 0:
            m, y = 12, y - 1
    return months


def _xml_items(text: str) -> list[dict]:
    root = ET.fromstring(text)
    return [{c.tag: c.text for c in item} for item in root.findall(".//item")]


def _bjd_code_for_gu(lawd_cd: str) -> str:
    """5자리 수집 시군구코드 → region_code에 존재하는 10자리 법정동코드(구 레벨)."""
    return region_bjd_code(lawd_cd)


class MolitAdapter(BaseAdapter):
    """아파트 매매·전월세 실거래가 수집."""
    source_code = "MOLIT_APT_TRADE"   # 잡로그·헬스 대표 코드

    _ENDPOINTS = [
        ("MOLIT_APT_TRADE",   "RTMSDataSvcAptTradeDev", "getRTMSDataSvcAptTradeDev", "SALE"),
        ("MOLIT_APT_PRESALE", "RTMSDataSvcSilvTrade",   "getRTMSDataSvcSilvTrade",   "PRESALE"),
        ("MOLIT_APT_RENT",    "RTMSDataSvcAptRent",     "getRTMSDataSvcAptRent",     "JEONSE"),
        ("MOLIT_VILLA_TRADE", "RTMSDataSvcRHTrade",     "getRTMSDataSvcRHTrade",     "SALE"),
        ("MOLIT_VILLA_RENT",  "RTMSDataSvcRHRent",      "getRTMSDataSvcRHRent",      "JEONSE"),
        ("MOLIT_OFFI_TRADE",  "RTMSDataSvcOffiTrade",   "getRTMSDataSvcOffiTrade",   "SALE"),
        ("MOLIT_OFFI_RENT",   "RTMSDataSvcOffiRent",    "getRTMSDataSvcOffiRent",    "JEONSE"),
    ]

    def run(self) -> int:
        months = _recent_months(3)
        total_new = 0
        total_fetched = 0
        # 엔드포인트(=source_code)별 결과 집계 → 소스별 헬스 기록.
        results = {
            src: {"attempted": 0, "succeeded": 0, "failed": 0, "reasons": []}
            for src, *_ in self._ENDPOINTS
        }

        for (src, svc_name, operation, base_trade_type), (lawd_cd, gu_name) in product(
            self._ENDPOINTS, collection_sigungu().items(),
        ):
            for ym in months:
                results[src]["attempted"] += 1
                try:
                    new = self._collect_one(src, svc_name, operation, lawd_cd, gu_name, ym, base_trade_type)
                    total_fetched += self._last_collect_total
                    total_new += new
                    results[src]["succeeded"] += 1
                except Exception as e:
                    code = error_code(e)
                    logger.warning("[%s] %s/%s 실패 error_code=%s", src, lawd_cd, ym, code)
                    results[src]["failed"] += 1
                    results[src]["reasons"].append(
                        FailureReason(self.source_code, src, lawd_cd, ym, code)
                    )

        for src, r in results.items():
            endpoint_result = CollectResult.build(
                attempted_count=r["attempted"],
                fetched_count=0,
                succeeded_count=r["succeeded"],
                failed_count=r["failed"],
                new_count=0,
                failure_reasons=r["reasons"],
            )
            self._mark_source_health_result(endpoint_result, source_code=src)

        logger.info("[MOLIT] 완료 신규 %d건", total_new)
        overall = CollectResult.build(
            attempted_count=sum(r["attempted"] for r in results.values()),
            fetched_count=total_fetched,
            succeeded_count=sum(r["succeeded"] for r in results.values()),
            failed_count=sum(r["failed"] for r in results.values()),
            new_count=total_new,
            failure_reasons=[reason for r in results.values() for reason in r["reasons"]],
        )
        self.record_collect_result(overall, health_recorded=True)
        return total_new

    def backfill_rent(self, months_back: int) -> int:
        """전월세(APT/빌라/오피스텔) 과거 N개월 백필.

        과거 계약이 TRANSACTION_NEW 알림·피드로 쏟아지지 않도록 이벤트 발행을 끈다.
        """
        self.emit_event = _noop_emit  # 인스턴스 속성이 메서드를 가려 발행 차단
        months = list(reversed(_recent_months(months_back)))
        rent_endpoints = [e for e in self._ENDPOINTS if e[3] == "JEONSE"]
        total_new = 0
        for (src, svc_name, operation, trade_type), (lawd_cd, gu_name) in product(
            rent_endpoints, collection_sigungu().items(),
        ):
            for ym in months:
                try:
                    total_new += self._collect_one(
                        src, svc_name, operation, lawd_cd, gu_name, ym, trade_type,
                    )
                except Exception as e:
                    logger.warning("[백필 %s] %s/%s 실패: %s", src, lawd_cd, ym, e)
        logger.info("[MOLIT 백필] 전월세 %d개월 완료 — 신규 %d건", months_back, total_new)
        return total_new

    def backfill_transactions(self, months_back: int, lawd_prefix: str | None = None) -> int:
        """전 거래유형 과거 N개월 백필 (이벤트 미발행). lawd_prefix로 시/도 한정(예: '41'=경기).

        V21 경기 편입 시 1회 실행용 — 기존 서울 데이터는 dedup_hash로 중복 무시되지만
        쿼터 절약을 위해 lawd_prefix 사용을 권장한다.
        """
        self.emit_event = _noop_emit  # 인스턴스 속성이 메서드를 가려 발행 차단
        months = list(reversed(_recent_months(months_back)))
        regions = {
            code: gu for code, gu in collection_sigungu().items()
            if not lawd_prefix or code.startswith(lawd_prefix)
        }
        total_new = 0
        for (src, svc_name, operation, trade_type), (lawd_cd, gu_name) in product(
            self._ENDPOINTS, regions.items(),
        ):
            for ym in months:
                try:
                    total_new += self._collect_one(
                        src, svc_name, operation, lawd_cd, gu_name, ym, trade_type,
                    )
                except Exception as e:
                    logger.warning("[백필 %s] %s/%s 실패: %s", src, lawd_cd, ym, e)
        logger.info("[MOLIT 백필] 전체유형 %d개월 (지역 %s, %d곳) — 신규 %d건",
                    months_back, lawd_prefix or "전체", len(regions), total_new)
        return total_new

    def _collect_one(
        self, source_code: str, svc_name: str, operation: str,
        lawd_cd: str, gu_name: str, deal_ymd: str, trade_type: str,
    ) -> int:
        self._last_collect_total = 0
        url = f"{_BASE}/{svc_name}/{operation}"
        items, raw_pages, page = [], [], 1
        bjd_code = _bjd_code_for_gu(lawd_cd)
        contract_month = f"{deal_ymd[:4]}-{deal_ymd[4:6]}"
        try:
            while True:
                r = self.client.get(url, params={
                    "serviceKey": SERVICE_KEY,
                    "LAWD_CD":   lawd_cd,
                    "DEAL_YMD":  deal_ymd,
                    "pageNo":    page,
                    "numOfRows": 1000,
                }, timeout=30)
                r.raise_for_status()
                raw_pages.append({
                    "request": {"lawdCd": lawd_cd, "dealYmd": deal_ymd, "page": page},
                    "responseXml": r.text,
                })
                batch = _xml_items(r.text)
                items.extend(batch)
                # 국토부 API는 totalCount가 XML에 포함됨
                root = ET.fromstring(r.text)
                total = int(root.findtext(".//totalCount") or 0)
                if page * 1000 >= total:
                    break
                page += 1
        except Exception:
            with get_conn() as conn:
                _insert_snapshot(
                    conn, source_code, bjd_code, contract_month,
                    all_pages_succeeded=False, item_count=len(items), page_count=len(raw_pages),
                )
            raise

        new_count = 0
        self._last_collect_total = len(items)

        with get_conn() as conn:
            for payload in raw_pages:
                self.save_raw(conn, payload, source_code)

        normalized = []
        for item in items:
            try:
                values = _normalize_transaction_item(
                    item, source_code, bjd_code, gu_name, trade_type,
                )
                if values is not None:
                    normalized.append(values)
            except Exception as e:
                logger.debug("행 스킵: %s — %s", e, item)

        # 취소 행보다 정상 행을 먼저 반영하고, 동일 fingerprint는 snapshot 내 occurrence를 센다.
        normalized.sort(key=lambda values: (
            values["source_item_key"] or "",
            values["cancelled"],
            values["cancelled_at_str"] or "",
        ))
        active_occurrences: Counter[str] = Counter()
        cancelled_occurrences: Counter[str] = Counter()

        with get_conn() as conn:
            batch_id = _insert_snapshot(
                conn, source_code, bjd_code, contract_month,
                all_pages_succeeded=True, item_count=len(items), page_count=len(raw_pages),
            )
            for values in normalized:
                try:
                    if source_code == "MOLIT_APT_TRADE":
                        occurrence_counter = (
                            cancelled_occurrences if values["cancelled"] else active_occurrences
                        )
                        occurrence_counter[values["source_item_key"]] += 1
                        occurrence = occurrence_counter[values["source_item_key"]]
                    else:
                        # 식별 필드가 확인되지 않은 endpoint는 기존 occurrence 1 경로를 유지한다.
                        occurrence = 1

                    with conn.transaction():
                        is_new = upsert_transaction(
                            conn=conn,
                            emitter=self.emit_event,
                            source_occurrence=occurrence,
                            reconciliation_batch_id=batch_id,
                            **values,
                        )
                    if is_new:
                        new_count += 1
                except Exception as e:
                    logger.debug("정규화 행 적재 스킵: %s — %s", e, values)

            if source_code == "MOLIT_APT_TRADE":
                discrepancy_count = _count_occurrence_discrepancies(
                    conn, source_code, bjd_code, contract_month, active_occurrences,
                )
                conn.execute(
                    "UPDATE transaction_source_snapshot SET discrepancy_count = %s WHERE id = %s",
                    (discrepancy_count, batch_id),
                )

        return new_count


def _normalize_transaction_item(
    item: dict,
    source_code: str,
    bjd_code: str,
    gu_name: str,
    trade_type: str,
) -> dict | None:
    """국토부 endpoint별 태그를 transaction upsert 입력으로 정규화한다."""
    complex_name = _clean(item.get("aptNm") or item.get("mhouseNm") or item.get("offiNm"))
    dong_name = _clean(item.get("umdNm") or item.get("법정동"))
    area_raw = _clean(item.get("excluUseAr") or item.get("전용면적"))
    area_m2 = float(area_raw) if area_raw else None
    floor_raw = _clean(item.get("floor") or item.get("층"))
    floor = int(floor_raw) if floor_raw else None
    price = _parse_price(item.get("dealAmount") or item.get("거래금액"))
    year = int(item.get("dealYear") or item.get("년") or 0)
    month = int(item.get("dealMonth") or item.get("월") or 0)
    day = int(item.get("dealDay") or item.get("일") or 1)
    if not (year and month):
        return None

    build_raw = _clean(item.get("buildYear") or item.get("건축년도"))
    build_year = int(build_raw) if build_raw and build_raw.isdigit() else None
    land_raw = _clean(item.get("landAr"))
    land_area_m2 = float(land_raw) if land_raw else None

    monthly_rent = None
    if trade_type == "JEONSE" and price is None:
        price = _parse_price(item.get("deposit") or item.get("보증금액"))
        monthly = _parse_price(item.get("monthlyRent") or item.get("월세금액"))
        if monthly and monthly > 0:
            actual_trade_type = "MONTHLY"
            monthly_rent = monthly
        else:
            actual_trade_type = "JEONSE"
    else:
        actual_trade_type = trade_type

    fingerprint = transaction_fingerprint(
        bjd_code,
        complex_name,
        area_m2,
        date(year, month, day),
        floor,
        price,
        actual_trade_type,
    )
    cancellation_type = _clean(item.get("cdealType")) if source_code == "MOLIT_APT_TRADE" else None

    return {
        "source_code": source_code,
        "bjd_code": bjd_code,
        "gu_name": gu_name,
        "dong_name": dong_name,
        "complex_name": complex_name,
        "trade_type": actual_trade_type,
        "area_m2": area_m2,
        "floor": floor,
        "price_manwon": price,
        "contract_year": year,
        "contract_month": month,
        "contract_day": day,
        "rgst_date_str": item.get("rgstDate") or item.get("등록일"),
        "build_year": build_year,
        "building_dong": _clean(item.get("aptDong")),
        "dealing_type": _clean(item.get("dealingGbn")),
        "jibun": _clean(item.get("jibun")),
        "land_area_m2": land_area_m2,
        "monthly_rent_manwon": monthly_rent,
        # 취소 응답 공통 필드를 fixture로 확인한 endpoint만 identity를 확정한다.
        "source_item_key": fingerprint if source_code == "MOLIT_APT_TRADE" else None,
        "cancelled": cancellation_type == "O",
        "cancelled_at_str": item.get("cdealDay") if cancellation_type == "O" else None,
    }


def _insert_snapshot(
    conn,
    endpoint_code: str,
    bjd_code: str,
    contract_month: str,
    *,
    all_pages_succeeded: bool,
    item_count: int,
    page_count: int,
) -> int:
    return conn.execute(
        """
        INSERT INTO transaction_source_snapshot
            (endpoint_code, bjd_code, contract_month, all_pages_succeeded, item_count, page_count)
        VALUES (%s, %s, %s, %s, %s, %s)
        RETURNING id
        """,
        (endpoint_code, bjd_code, contract_month, all_pages_succeeded, item_count, page_count),
    ).fetchone()["id"]


def _count_occurrence_discrepancies(
    conn,
    source_code: str,
    bjd_code: str,
    contract_month: str,
    snapshot_counts: Counter[str],
) -> int:
    rows = conn.execute(
        """
        SELECT COALESCE(source_item_key, dedup_hash) AS item_key, count(*) AS occurrence_count
        FROM real_estate_transactions
        WHERE source_code = %s
          AND bjd_code = %s
          AND contract_month = %s
          AND cancelled = false
        GROUP BY COALESCE(source_item_key, dedup_hash)
        """,
        (source_code, bjd_code, contract_month),
    ).fetchall()
    return sum(
        max(0, row["occurrence_count"] - snapshot_counts.get(row["item_key"], 0))
        for row in rows
    )


def _noop_emit(*args, **kwargs) -> None:
    pass


def _parse_price(val: str | None) -> int | None:
    if not val:
        return None
    cleaned = val.replace(",", "").strip()
    return int(cleaned) if cleaned.lstrip("-").isdigit() else None


def _clean(val: str | None) -> str | None:
    """공백 trim 후 빈 문자열이면 None (국토부는 빈 값을 ' '로 줌)."""
    if not val:
        return None
    s = val.strip()
    return s or None
