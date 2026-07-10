"""국토부 실거래가 어댑터 — 아파트/연립다세대/오피스텔 × 매매/전월세."""
import logging
import xml.etree.ElementTree as ET
from datetime import date
from itertools import product

from ..common.db import get_conn
from ..common.regions import active_sigungu
from ..common.settings import SERVICE_KEY
from ..normalize.transaction import upsert_transaction
from .base import BaseAdapter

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
    """5자리 시군구코드 → 10자리 법정동코드(구 레벨)."""
    return lawd_cd + "00000"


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
        results = {src: {"ok": False, "err": None} for src, *_ in self._ENDPOINTS}

        for (src, svc_name, operation, base_trade_type), (lawd_cd, gu_name) in product(
            self._ENDPOINTS, active_sigungu().items(),
        ):
            for ym in months:
                try:
                    new = self._collect_one(src, svc_name, operation, lawd_cd, gu_name, ym, base_trade_type)
                    total_fetched += self._last_collect_total
                    total_new += new
                    results[src]["ok"] = True
                except Exception as e:
                    logger.warning("[%s] %s/%s 실패: %s", src, lawd_cd, ym, e)
                    results[src]["err"] = str(e)[:300]

        for src, r in results.items():
            self._mark_source_health(r["ok"], r["err"], source_code=src)

        logger.info("[MOLIT] 완료 신규 %d건", total_new)
        self.record_collect_stats(total_fetched, total_new)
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
            rent_endpoints, active_sigungu().items(),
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
            code: gu for code, gu in active_sigungu().items()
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

        bjd_code = _bjd_code_for_gu(lawd_cd)
        new_count = 0
        self._last_collect_total = len(items)

        with get_conn() as conn:
            for payload in raw_pages:
                self.save_raw(conn, payload, source_code)

        with get_conn() as conn:
            for item in items:
                try:
                    # 공통 필드 추출 (APT/연립/오피스텔 태그명 혼용)
                    # 아파트=aptNm, 연립다세대=mhouseNm, 오피스텔=offiNm (국토부 태그 상이)
                    complex_name = (item.get("aptNm") or item.get("mhouseNm")
                                    or item.get("offiNm"))
                    dong_name    = item.get("umdNm") or item.get("법정동")
                    area_raw     = item.get("excluUseAr") or item.get("전용면적")
                    area_m2      = float(area_raw) if area_raw else None
                    floor_raw    = item.get("floor") or item.get("층")
                    floor        = int(floor_raw) if floor_raw else None
                    price_raw    = item.get("dealAmount") or item.get("거래금액")
                    price        = _parse_price(price_raw)
                    year         = int(item.get("dealYear") or item.get("년") or 0)
                    month        = int(item.get("dealMonth") or item.get("월") or 0)
                    day          = int(item.get("dealDay") or item.get("일") or 1)
                    rgst_date    = item.get("rgstDate") or item.get("등록일")
                    build_raw    = item.get("buildYear") or item.get("건축년도")
                    build_year   = int(build_raw) if build_raw and str(build_raw).strip().isdigit() else None
                    # 상세 정보(소스별 제공 여부 상이 → 없으면 None)
                    building_dong = _clean(item.get("aptDong"))          # 건물 동(아파트 매매)
                    dealing_type  = _clean(item.get("dealingGbn"))       # 중개/직거래(매매)
                    jibun         = _clean(item.get("jibun"))
                    land_raw      = item.get("landAr")                   # 대지권면적(빌라 매매)
                    land_area_m2  = float(land_raw) if land_raw and land_raw.strip() else None

                    # 전월세는 거래금액 대신 보증금/월세. 가격엔 보증금, 월세액은 별도 보존.
                    monthly_rent = None
                    if trade_type == "JEONSE" and price is None:
                        deposit  = _parse_price(item.get("deposit") or item.get("보증금액"))
                        monthly  = _parse_price(item.get("monthlyRent") or item.get("월세금액"))
                        price    = deposit  # 보증금을 가격으로 저장
                        if monthly and monthly > 0:
                            actual_trade_type = "MONTHLY"
                            monthly_rent = monthly
                        else:
                            actual_trade_type = "JEONSE"
                    else:
                        actual_trade_type = trade_type

                    if not (year and month):
                        continue

                    with conn.transaction():
                        is_new = upsert_transaction(
                            conn          = conn,
                            source_code   = source_code,
                            bjd_code      = bjd_code,
                            gu_name       = gu_name,
                            dong_name     = dong_name,
                            complex_name  = complex_name,
                            trade_type    = actual_trade_type,
                            area_m2       = area_m2,
                            floor         = floor,
                            price_manwon  = price,
                            contract_year = year,
                            contract_month= month,
                            contract_day  = day,
                            rgst_date_str = rgst_date,
                            emitter       = self.emit_event,
                            build_year    = build_year,
                            building_dong = building_dong,
                            dealing_type  = dealing_type,
                            jibun         = jibun,
                            land_area_m2  = land_area_m2,
                            monthly_rent_manwon = monthly_rent,
                        )
                    if is_new:
                        new_count += 1
                except Exception as e:
                    logger.debug("행 스킵: %s — %s", e, item)

        return new_count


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
