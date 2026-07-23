"""한국부동산원 R-ONE 월간 자치구 아파트 매매가격지수 adapter."""

from __future__ import annotations

import hashlib
import json
import logging
import re
from collections import defaultdict
from datetime import date, datetime, timezone
from decimal import ROUND_HALF_UP, Decimal, InvalidOperation

from ..common.db import get_conn
from ..common.settings import RONE_KEY
from ..normalize.market_index import upsert_snapshot
from .base import BaseAdapter, CollectResult, FailureReason, error_code

logger = logging.getLogger(__name__)

_URL = "https://www.reb.or.kr/r-one/openapi/SttsApiTblData.do"
_TABLE_ID = "A_2024_00045"
_ITEM_ID = "100001"
_PAGE_SIZE = 1000
_AUDIT_MONTHS = 48

# 한국부동산원 2025-07-14 통계코드 catalog의 서울 25개 자치구 분류.
_SEOUL_CLASS_TO_SIGUNGU = {
    "530011": "11110",
    "530012": "11140",
    "530013": "11170",
    "530015": "11200",
    "530016": "11215",
    "530017": "11230",
    "530018": "11260",
    "530019": "11290",
    "530020": "11305",
    "530021": "11320",
    "530022": "11350",
    "530024": "11380",
    "530025": "11410",
    "530026": "11440",
    "530029": "11470",
    "530030": "11500",
    "530031": "11530",
    "530032": "11545",
    "530033": "11560",
    "530034": "11590",
    "530035": "11620",
    "530037": "11650",
    "530038": "11680",
    "530039": "11710",
    "530040": "11740",
}


class RoneApiError(RuntimeError):
    def __init__(self, code: str) -> None:
        super().__init__(code)
        self.code = code


def _month_identifiers(
    as_of: date | None = None,
    *,
    count: int = _AUDIT_MONTHS,
) -> tuple[str, ...]:
    """공표 지연을 고려해 직전 월까지의 YYYYMM 식별자를 오래된 순서로 반환한다."""
    current = (as_of or date.today()).replace(day=1)
    year = current.year
    month = current.month - 1
    if month == 0:
        year -= 1
        month = 12

    identifiers: list[str] = []
    for _ in range(count):
        identifiers.append(f"{year:04d}{month:02d}")
        month -= 1
        if month == 0:
            year -= 1
            month = 12
    return tuple(reversed(identifiers))


def _rows(payload: dict) -> list[dict]:
    result = payload.get("RESULT")
    if isinstance(result, dict):
        raw_code = str(result.get("CODE") or "UNKNOWN")
        code = re.sub(r"[^A-Z0-9]+", "_", raw_code.upper()).strip("_")
        raise RoneApiError(f"RONE_{code or 'UNKNOWN'}")

    envelope = payload.get("SttsApiTblData")
    if isinstance(envelope, dict):
        rows = envelope.get("row")
        return rows if isinstance(rows, list) else []
    if isinstance(envelope, list):
        for part in envelope:
            if isinstance(part, dict) and isinstance(part.get("row"), list):
                return part["row"]
    return []


def _base_month(value: object) -> str | None:
    text = str(value or "")
    match = re.search(r"([0-9]{4})[^0-9]?([0-9]{2})", text)
    if match is None:
        return None
    month = int(match.group(2))
    if not 1 <= month <= 12:
        return None
    return f"{match.group(1)}-{month:02d}"


def _value(value: object) -> Decimal | None:
    try:
        parsed = Decimal(str(value).replace(",", "").strip())
    except (InvalidOperation, AttributeError):
        return None
    if not parsed.is_finite():
        return None
    return parsed.quantize(Decimal("0.000001"), rounding=ROUND_HALF_UP)


def _row_hash(row: dict) -> str:
    canonical = json.dumps(row, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode()).hexdigest()


class RoneAptSaleIndexAdapter(BaseAdapter):
    source_code = "REB_RONE_APT_INDEX"

    def run(self) -> int:
        if not RONE_KEY:
            raise RuntimeError("RONE_API_KEY_MISSING")

        observed_at = datetime.now(timezone.utc)
        fetched_count = 0
        new_count = 0
        succeeded_count = 0
        failure_reasons: list[FailureReason] = []
        observed_sigungu: set[str] = set()
        sigungu_by_month: dict[str, set[str]] = defaultdict(set)
        rows_by_sigungu: dict[str, int] = defaultdict(int)
        unit_names: set[str] = set()
        invalid_rows = 0
        out_of_scope_rows = 0
        eligible_rows = 0
        revisions_appended = 0
        corrections_appended = 0

        months = _month_identifiers()
        for month_identifier in months:
            try:
                rows, raw_pages = self._fetch_month(month_identifier)
                fetched_count += len(rows)
                with get_conn() as conn:
                    for raw_page in raw_pages:
                        self.save_raw(conn, raw_page)
                    for row in rows:
                        if str(row.get("STATBL_ID") or _TABLE_ID) != _TABLE_ID:
                            out_of_scope_rows += 1
                            continue
                        item_id = row.get("ITM_ID")
                        if item_id is not None and str(item_id) != _ITEM_ID:
                            out_of_scope_rows += 1
                            continue
                        class_id = str(row.get("CLS_ID") or "")
                        sigungu_code = _SEOUL_CLASS_TO_SIGUNGU.get(class_id)
                        base_month = _base_month(row.get("WRTTIME_IDTFR_ID"))
                        value = _value(row.get("DTA_VAL"))
                        if sigungu_code is None:
                            out_of_scope_rows += 1
                            continue
                        if base_month is None or value is None:
                            invalid_rows += 1
                            continue
                        eligible_rows += 1
                        observed_sigungu.add(sigungu_code)
                        sigungu_by_month[base_month].add(sigungu_code)
                        rows_by_sigungu[sigungu_code] += 1
                        unit_name = str(row.get("UI_NM") or "").strip()
                        if unit_name:
                            unit_names.add(unit_name)
                        index_code = f"RONE_APT_SALE_{sigungu_code}"
                        previous = conn.execute(
                            """
                            SELECT value
                            FROM market_index_snapshots
                            WHERE index_code=%s AND base_month=%s
                            """,
                            (index_code, base_month),
                        ).fetchone()
                        changed = previous is None or previous["value"] != value
                        is_new = upsert_snapshot(
                            conn,
                            index_code,
                            base_month,
                            value,
                            self.emit_event,
                            emit_event=False,
                            observed_at=observed_at,
                            published_at=None,
                            source_payload_hash=_row_hash(row),
                        )
                        if changed:
                            revisions_appended += 1
                            corrections_appended += int(previous is not None)
                        new_count += int(is_new)
                succeeded_count += 1
            except Exception as exc:
                code = error_code(exc)
                failure_reasons.append(
                    FailureReason(
                        self.source_code,
                        "SttsApiTblData",
                        "서울 25개 자치구",
                        month_identifier,
                        exc.code if isinstance(exc, RoneApiError) else code,
                    )
                )
                logger.warning(
                    "[RONE] %s 수집 실패 error_code=%s",
                    month_identifier,
                    exc.code if isinstance(exc, RoneApiError) else code,
                )

        missing_sigungu = sorted(set(_SEOUL_CLASS_TO_SIGUNGU.values()) - observed_sigungu)
        complete_months = sorted(
            month
            for month, sigungu in sigungu_by_month.items()
            if len(sigungu) == len(_SEOUL_CLASS_TO_SIGUNGU)
        )
        incomplete_months = {
            month: {
                "observedGuCount": len(sigungu),
                "missingSigunguCodes": sorted(
                    set(_SEOUL_CLASS_TO_SIGUNGU.values()) - sigungu
                ),
            }
            for month, sigungu in sorted(sigungu_by_month.items())
            if len(sigungu) != len(_SEOUL_CLASS_TO_SIGUNGU)
        }
        failed_months = [
            reason.period for reason in failure_reasons if reason.period is not None
        ]
        excluded_count = out_of_scope_rows + invalid_rows
        details = {
            "source": self.source_code,
            "table_id": _TABLE_ID,
            "item_id": _ITEM_ID,
            "cycle": "MM",
            "requested_months": list(months),
            "expected_seoul_gu_count": 25,
            "observed_seoul_gu_count": len(observed_sigungu),
            "missing_sigungu_codes": missing_sigungu,
            "observed_month_count": len(sigungu_by_month),
            "complete_month_count": len(complete_months),
            "complete_months": complete_months,
            "incomplete_months": incomplete_months,
            "failed_months": failed_months,
            "earliest_base_month": min(sigungu_by_month, default=None),
            "latest_base_month": max(sigungu_by_month, default=None),
            "rows_by_sigungu": dict(sorted(rows_by_sigungu.items())),
            "unit_names": sorted(unit_names),
            "eligible_rows": eligible_rows,
            "out_of_scope_rows": out_of_scope_rows,
            "invalid_rows": invalid_rows,
            "revisions_appended": revisions_appended,
            "corrections_appended": corrections_appended,
            "published_at_available": False,
            "known_at_policy": "FIRST_SEEN_AT",
            "evaluation_eligible": False,
        }
        self.record_collect_result(
            CollectResult.build(
                attempted_count=len(months),
                fetched_count=fetched_count,
                succeeded_count=succeeded_count,
                failed_count=len(months) - succeeded_count,
                new_count=new_count,
                duplicate_count=max(
                    eligible_rows - new_count - corrections_appended,
                    0,
                ),
                excluded_count=excluded_count,
                failure_reasons=failure_reasons,
                details=details,
            )
        )
        logger.info(
            "[RONE] 원천 %d건, 신규 %d건, revision %d건, 서울 자치구 %d/25",
            fetched_count,
            new_count,
            revisions_appended,
            len(observed_sigungu),
        )
        return new_count

    def _fetch_month(self, month_identifier: str) -> tuple[list[dict], list[dict]]:
        all_rows: list[dict] = []
        raw_pages: list[dict] = []
        page = 1
        while True:
            response = self.client.get(
                _URL,
                params={
                    "KEY": RONE_KEY,
                    "Type": "json",
                    "pIndex": page,
                    "pSize": _PAGE_SIZE,
                    "STATBL_ID": _TABLE_ID,
                    "DTACYCLE_CD": "MM",
                    "WRTTIME_IDTFR_ID": month_identifier,
                },
                timeout=30,
            )
            response.raise_for_status()
            payload = response.json()
            batch = _rows(payload)
            if not batch and page == 1:
                raise ValueError("RONE_ROWS_MISSING")
            all_rows.extend(batch)
            raw_pages.append(
                {
                    "request": {
                        "tableId": _TABLE_ID,
                        "cycle": "MM",
                        "month": month_identifier,
                        "page": page,
                        "pageSize": _PAGE_SIZE,
                    },
                    "response": payload,
                }
            )
            if len(batch) < _PAGE_SIZE:
                break
            page += 1
        return all_rows, raw_pages
