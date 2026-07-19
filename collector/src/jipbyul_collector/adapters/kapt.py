"""K-apt 공동주택 목록·기본정보를 실거래 단지 레지스트리에 연결한다."""

import logging
import threading
import time
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor, as_completed
from decimal import Decimal, InvalidOperation

from ..common.db import get_conn
from ..common.settings import SERVICE_KEY
from ..normalize.complex_registry import normalize_complex_name
from .base import BaseAdapter, CollectResult, FailureReason, error_code

logger = logging.getLogger(__name__)

_LIST_URL = "https://apis.data.go.kr/1613000/AptListService3/getSidoAptList3"
_BASIC_URL = "https://apis.data.go.kr/1613000/AptBasisInfoServiceV4/getAphusBassInfoV4"
_SIDO_CODES = ("11", "41")
_PAGE_SIZE = 1000
_BASIC_WORKERS = 4
_BASIC_REQUEST_INTERVAL_SECONDS = 0.15
_basic_rate_lock = threading.Lock()
_basic_next_request_at = 0.0


class KaptBasicAdapter(BaseAdapter):
    """서울·경기 K-apt 단지 중 실거래 레지스트리와 유일하게 일치하는 세대수를 갱신한다."""

    source_code = "KAPT_BASIC"

    def run(self) -> int:
        list_payloads: list[dict] = []
        listed: list[dict] = []
        for sido_code in _SIDO_CODES:
            items, payloads = self._fetch_sido(sido_code)
            listed.extend(items)
            list_payloads.extend(payloads)

        registry = _load_registry_candidates()
        listed_by_key: dict[tuple[str, str], list[dict]] = defaultdict(list)
        for item in listed:
            kapt_code = _text(item.get("kaptCode"))
            bjd_code = _text(item.get("bjdCode"))
            complex_norm = normalize_complex_name(_text(item.get("kaptName")))
            if kapt_code and bjd_code and len(bjd_code) >= 5 and complex_norm:
                listed_by_key[(bjd_code[:5], complex_norm)].append(item)

        matches: list[tuple[int, str]] = []
        ambiguous_count = 0
        for key, registry_ids in registry.items():
            list_items = listed_by_key.get(key, [])
            if len(registry_ids) == 1 and len(list_items) == 1:
                matches.append((registry_ids[0], list_items[0]["kaptCode"]))
            elif list_items:
                ambiguous_count += len(list_items)

        successes: list[tuple[int, str, int, dict]] = []
        failures: list[FailureReason] = []
        with ThreadPoolExecutor(max_workers=min(_BASIC_WORKERS, len(matches) or 1)) as executor:
            futures = {
                executor.submit(self._fetch_basic, kapt_code): (registry_id, kapt_code)
                for registry_id, kapt_code in matches
            }
            completed = as_completed(futures)
            for future in completed:
                registry_id, kapt_code = futures[future]
                try:
                    payload = future.result()
                    household_count = _household_count(payload)
                    if household_count is None:
                        raise ValueError("INVALID_HOUSEHOLD_COUNT")
                    successes.append((registry_id, kapt_code, household_count, payload))
                except Exception as exc:  # 개별 단지 실패는 다른 단지 갱신을 막지 않는다.
                    code = error_code(exc)
                    if isinstance(exc, ValueError):
                        code = str(exc)
                    failures.append(
                        FailureReason(
                            self.source_code,
                            "getAphusBassInfoV4",
                            None,
                            kapt_code,
                            code,
                        )
                    )

        updated = 0
        with get_conn() as conn:
            for payload in list_payloads:
                self.save_raw(conn, payload)
            for registry_id, kapt_code, household_count, payload in successes:
                self.save_raw(conn, payload)
                result = conn.execute(
                    """
                    UPDATE housing_complex
                    SET kapt_code=%s, household_count=%s,
                        household_count_updated_at=now(), updated_at=now()
                    WHERE id=%s
                    """,
                    (kapt_code, household_count, registry_id),
                )
                updated += result.rowcount

        attempted = len(matches)
        result = CollectResult.build(
            attempted_count=attempted,
            fetched_count=len(successes),
            succeeded_count=len(successes),
            failed_count=len(failures),
            new_count=updated,
            excluded_count=max(len(listed) - len(matches), 0),
            failure_reasons=failures,
        )
        self.record_collect_result(result)
        logger.info(
            "[KAPT] 목록 %d건, 유일 매칭 %d건, 모호 %d건, 세대수 갱신 %d건",
            len(listed),
            len(matches),
            ambiguous_count,
            updated,
        )
        return updated

    def _fetch_sido(self, sido_code: str) -> tuple[list[dict], list[dict]]:
        items: list[dict] = []
        payloads: list[dict] = []
        page = 1
        while True:
            response = self.client.get(
                _LIST_URL,
                params={
                    "serviceKey": SERVICE_KEY,
                    "sidoCode": sido_code,
                    "pageNo": page,
                    "numOfRows": _PAGE_SIZE,
                },
                timeout=30,
            )
            response.raise_for_status()
            payload = response.json()
            body = _response_body(payload)
            batch = _items(body.get("items"))
            items.extend(batch)
            payloads.append(
                {
                    "request": {"sidoCode": sido_code, "page": page},
                    "response": payload,
                }
            )
            total = _integer(body.get("totalCount")) or 0
            if page * _PAGE_SIZE >= total:
                break
            page += 1
        return items, payloads

    def _fetch_basic(self, kapt_code: str) -> dict:
        for attempt in range(3):
            _wait_for_basic_request_slot()
            response = self.client.get(
                _BASIC_URL,
                params={"serviceKey": SERVICE_KEY, "kaptCode": kapt_code},
                timeout=30,
            )
            if response.status_code != 429 or attempt == 2:
                response.raise_for_status()
                payload = response.json()
                _response_body(payload)
                return {
                    "request": {"kaptCode": kapt_code},
                    "response": payload,
                }
            time.sleep(2**attempt)
        raise RuntimeError("KAPT_BASIC_RETRY_EXHAUSTED")


def _load_registry_candidates() -> dict[tuple[str, str], list[int]]:
    with get_conn() as conn:
        rows = conn.execute(
            """
            SELECT DISTINCT hc.id, rc.sigungu_code, hc.complex_norm
            FROM housing_complex hc
            JOIN region_code rc
              ON rc.gu_name=hc.gu_name AND rc.dong_name IS NULL
            WHERE (
                hc.household_count IS NULL
                OR hc.household_count_updated_at < now() - interval '6 days'
            )
              AND EXISTS (
                SELECT 1
                FROM real_estate_transactions t
                WHERE t.cancelled=false
                  AND t.source_code LIKE 'MOLIT_APT_%'
                  AND t.gu_name=hc.gu_name
                  AND regexp_replace(
                      t.complex_name, '[[:space:]()0-9차]', '', 'g'
                  )=hc.complex_norm
            )
            """
        ).fetchall()
    candidates: dict[tuple[str, str], list[int]] = defaultdict(list)
    for row in rows:
        candidates[(row["sigungu_code"], row["complex_norm"])].append(row["id"])
    return candidates


def _response_body(payload: dict) -> dict:
    response = payload.get("response", payload)
    header = response.get("header") or {}
    result_code = str(header.get("resultCode") or "")
    if result_code not in {"00", "000"}:
        raise ValueError(f"KAPT_RESULT_{result_code or 'MISSING'}")
    body = response.get("body")
    if not isinstance(body, dict):
        raise ValueError("KAPT_BODY_MISSING")
    return body


def _items(value: object) -> list[dict]:
    if isinstance(value, dict):
        value = value.get("item", value)
    if isinstance(value, dict):
        return [value]
    if isinstance(value, list):
        return [item for item in value if isinstance(item, dict)]
    return []


def _household_count(raw_payload: dict) -> int | None:
    payload = raw_payload.get("response", raw_payload)
    body = _response_body(payload)
    item = body.get("item")
    if not isinstance(item, dict):
        return None
    return _integer(item.get("kaptdaCnt")) or _integer(item.get("hoCnt"))


def _integer(value: object) -> int | None:
    if value is None or isinstance(value, bool):
        return None
    text = str(value).replace(",", "").strip()
    try:
        number = Decimal(text)
    except InvalidOperation:
        return None
    if not number.is_finite() or number != number.to_integral_value():
        return None
    parsed = int(number)
    return parsed if parsed > 0 else None


def _text(value: object) -> str | None:
    if value is None:
        return None
    text = str(value).strip()
    return text or None


def _wait_for_basic_request_slot() -> None:
    global _basic_next_request_at
    with _basic_rate_lock:
        now = time.monotonic()
        if _basic_next_request_at > now:
            time.sleep(_basic_next_request_at - now)
        _basic_next_request_at = time.monotonic() + _BASIC_REQUEST_INTERVAL_SECONDS
