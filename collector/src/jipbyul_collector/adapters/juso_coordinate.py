"""행정안전부 도로명주소 검색·좌표제공 API adapter."""

from __future__ import annotations

import hashlib
import json
import logging
import re
import threading
import time
from datetime import datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation

from ..common.db import get_conn
from ..common.settings import JUSO_COORD_BATCH_SIZE, JUSO_COORD_KEY, JUSO_SEARCH_KEY
from ..normalize.phase1_identity import append_complex_coordinates
from .base import BaseAdapter, CollectResult, FailureReason, error_code

logger = logging.getLogger(__name__)

_SEARCH_URL = "https://business.juso.go.kr/addrlink/addrLinkApi.do"
_COORD_URL = "https://business.juso.go.kr/addrlink/addrCoordApi.do"
_COORD_REQUEST_INTERVAL_SECONDS = 0.55
_coord_rate_lock = threading.Lock()
_coord_next_request_at = 0.0


class JusoApiError(RuntimeError):
    def __init__(self, endpoint: str, code: str) -> None:
        super().__init__(f"JUSO_{endpoint.upper()}_{code}")
        self.endpoint = endpoint
        self.code = code


class JusoCoordinateAdapter(BaseAdapter):
    source_code = "JUSO_COORDINATE"

    def run(self) -> int:
        if not JUSO_SEARCH_KEY:
            raise RuntimeError("JUSO_SEARCH_API_KEY_MISSING")
        if not JUSO_COORD_KEY:
            raise RuntimeError("JUSO_COORD_API_KEY_MISSING")

        candidates = _load_candidates(JUSO_COORD_BATCH_SIZE)
        observed_at = datetime.now(timezone.utc)
        raw_payloads: list[dict] = []
        successes: list[tuple[dict, dict, Decimal, Decimal, str]] = []
        outcomes: list[tuple[dict, str, str | None, str | None, datetime | None]] = []
        failures: list[FailureReason] = []
        metrics = {
            "source": self.source_code,
            "coordinate_system_source": "EPSG:5179",
            "coordinate_system_stored": "EPSG:4326",
            "batch_size": JUSO_COORD_BATCH_SIZE,
            "eligible_rows": len(candidates),
            "matched_rows": 0,
            "no_match_rows": 0,
            "ambiguous_rows": 0,
            "failed_rows": 0,
            "revisions_appended": 0,
            "evaluation_eligible": False,
        }

        for candidate in candidates:
            try:
                keyword = _search_keyword(candidate["exact_address"])
                search_payload = self._search(keyword)
                raw_payloads.append(
                    {
                        "request": {
                            "endpoint": "address_search",
                            "complex_id": str(candidate["complex_id"]),
                            "source_address": candidate["exact_address"],
                            "keyword": keyword,
                        },
                        "response": search_payload,
                    }
                )
                address_rows = _response_rows(search_payload, "search")
                pnu_rows = [
                    row
                    for row in address_rows
                    if _text(row.get("bdMgtSn"))
                    and _text(row.get("bdMgtSn"))[:19] == candidate["pnu"]
                ]
                if not pnu_rows:
                    metrics["no_match_rows"] += 1
                    outcomes.append(
                        (
                            candidate,
                            "NO_MATCH",
                            None,
                            None,
                            observed_at + timedelta(days=30),
                        )
                    )
                    continue
                if len(pnu_rows) != 1:
                    metrics["ambiguous_rows"] += 1
                    outcomes.append(
                        (
                            candidate,
                            "AMBIGUOUS",
                            None,
                            None,
                            observed_at + timedelta(days=30),
                        )
                    )
                    continue

                address_row = pnu_rows[0]
                coordinate_payload = self._coordinate(address_row)
                raw_payloads.append(
                    {
                        "request": {
                            "endpoint": "coordinate_lookup",
                            "complex_id": str(candidate["complex_id"]),
                            "admCd": _text(address_row.get("admCd")),
                            "rnMgtSn": _text(address_row.get("rnMgtSn")),
                            "udrtYn": _text(address_row.get("udrtYn")),
                            "buldMnnm": _text(address_row.get("buldMnnm")),
                            "buldSlno": _text(address_row.get("buldSlno")),
                        },
                        "response": coordinate_payload,
                    }
                )
                coordinate_rows = _response_rows(coordinate_payload, "coordinate")
                matching_coordinates = [
                    row
                    for row in coordinate_rows
                    if _address_key(row) == _address_key(address_row)
                ]
                if len(matching_coordinates) != 1:
                    status = "NO_MATCH" if not matching_coordinates else "AMBIGUOUS"
                    metrics[f"{status.lower()}_rows"] += 1
                    outcomes.append(
                        (
                            candidate,
                            status,
                            None,
                            None,
                            observed_at + timedelta(days=30),
                        )
                    )
                    continue

                coordinate_row = matching_coordinates[0]
                easting = _coordinate_value(coordinate_row.get("entX"), "EASTING")
                northing = _coordinate_value(coordinate_row.get("entY"), "NORTHING")
                payload_hash = _payload_hash(coordinate_row)
                address_key = ":".join(_address_key(coordinate_row))
                successes.append(
                    (candidate, coordinate_row, easting, northing, payload_hash)
                )
                outcomes.append((candidate, "MATCHED", address_key, None, None))
                metrics["matched_rows"] += 1
            except JusoApiError as exc:
                if exc.code in {"E0001", "E0002", "E0006"}:
                    raise
                metrics["failed_rows"] += 1
                outcomes.append(
                    (
                        candidate,
                        "FAILED",
                        None,
                        f"JUSO_{exc.endpoint.upper()}_{exc.code}",
                        observed_at + timedelta(days=1),
                    )
                )
                failures.append(
                    FailureReason(
                        self.source_code,
                        exc.endpoint,
                        None,
                        candidate["source_complex_key"],
                        f"JUSO_{exc.code}",
                    )
                )
            except Exception as exc:
                code = error_code(exc)
                if isinstance(exc, ValueError):
                    code = str(exc)
                metrics["failed_rows"] += 1
                outcomes.append(
                    (
                        candidate,
                        "FAILED",
                        None,
                        code,
                        observed_at + timedelta(days=1),
                    )
                )
                failures.append(
                    FailureReason(
                        self.source_code,
                        "geocode",
                        None,
                        candidate["source_complex_key"],
                        code,
                    )
                )

        with get_conn() as conn:
            for payload in raw_payloads:
                self.save_raw(conn, payload)
            success_by_complex_id = {
                candidate["complex_id"]: (easting, northing, payload_hash)
                for candidate, _, easting, northing, payload_hash in successes
            }
            for candidate, status, matched_address_key, last_error_code, retry_after in outcomes:
                if status == "MATCHED":
                    easting, northing, payload_hash = success_by_complex_id[
                        candidate["complex_id"]
                    ]
                    appended = append_complex_coordinates(
                        conn,
                        complex_id=candidate["complex_id"],
                        easting=easting,
                        northing=northing,
                        known_at=observed_at,
                        source_payload_hash=payload_hash,
                    )
                    metrics["revisions_appended"] += int(appended)
                _record_status(
                    conn,
                    candidate=candidate,
                    status=status,
                    matched_address_key=matched_address_key,
                    last_error_code=last_error_code,
                    observed_at=observed_at,
                    retry_after=retry_after,
                )

        attempted = len(candidates)
        failed = metrics["failed_rows"]
        succeeded = attempted - failed
        result = CollectResult.build(
            attempted_count=attempted,
            fetched_count=len(successes),
            succeeded_count=succeeded,
            failed_count=failed,
            new_count=metrics["revisions_appended"],
            excluded_count=metrics["no_match_rows"] + metrics["ambiguous_rows"],
            failure_reasons=failures,
            details=metrics,
        )
        self.record_collect_result(result)
        logger.info(
            "[JUSO_COORD] 대상 %d건, 매칭 %d건, 좌표 revision %d건, 실패 %d건",
            attempted,
            metrics["matched_rows"],
            metrics["revisions_appended"],
            failed,
        )
        return metrics["revisions_appended"]

    def _search(self, exact_address: str) -> dict:
        response = self.client.get(
            _SEARCH_URL,
            params={
                "confmKey": JUSO_SEARCH_KEY,
                "currentPage": 1,
                "countPerPage": 100,
                "keyword": exact_address,
                "resultType": "json",
            },
            timeout=30,
        )
        response.raise_for_status()
        return response.json()

    def _coordinate(self, address_row: dict) -> dict:
        _wait_for_coordinate_request_slot()
        response = self.client.get(
            _COORD_URL,
            params={
                "confmKey": JUSO_COORD_KEY,
                "admCd": _required(address_row, "admCd"),
                "rnMgtSn": _required(address_row, "rnMgtSn"),
                "udrtYn": _required(address_row, "udrtYn"),
                "buldMnnm": _required(address_row, "buldMnnm"),
                "buldSlno": _required(address_row, "buldSlno"),
                "resultType": "json",
            },
            timeout=30,
        )
        response.raise_for_status()
        return response.json()


def _load_candidates(limit: int) -> list[dict]:
    with get_conn() as conn:
        rows = conn.execute(
            """
            SELECT revision.complex_id, revision.exact_address,
                   alias.source_complex_key, alias.source_ref_id AS pnu
            FROM housing_complex_revision revision
            JOIN housing_complex_source_alias_revision alias
              ON alias.complex_id=revision.complex_id
             AND alias.source_code='REB_COMPLEX_IDENTITY'
             AND alias.alias_action='UPSERT'
             AND NOT EXISTS (
                SELECT 1 FROM housing_complex_source_alias_revision next_alias
                WHERE next_alias.supersedes_revision_id=alias.id
             )
            LEFT JOIN housing_complex_geocode_status geocode
              ON geocode.complex_id=revision.complex_id
            WHERE revision.location IS NULL
              AND revision.exact_address IS NOT NULL
              AND alias.source_ref_id ~ '^[0-9]{19}$'
              AND NOT EXISTS (
                SELECT 1 FROM housing_complex_revision next_revision
                WHERE next_revision.supersedes_revision_id=revision.id
              )
              AND (
                geocode.complex_id IS NULL
                OR geocode.retry_after <= now()
                OR revision.known_at > geocode.last_attempted_at
              )
            ORDER BY (geocode.complex_id IS NULL) DESC,
                     geocode.retry_after NULLS FIRST,
                     revision.complex_id
            LIMIT %s
            """,
            (limit,),
        ).fetchall()
    return [dict(row) for row in rows]


def _record_status(
    conn,
    *,
    candidate: dict,
    status: str,
    matched_address_key: str | None,
    last_error_code: str | None,
    observed_at: datetime,
    retry_after: datetime | None,
) -> None:
    conn.execute(
        """
        INSERT INTO housing_complex_geocode_status
            (complex_id, source_code, source_address_hash, status, attempt_count,
             matched_address_key, last_error_code, last_attempted_at, retry_after)
        VALUES (%s, 'JUSO_COORDINATE', %s, %s, 1, %s, %s, %s, %s)
        ON CONFLICT (complex_id) DO UPDATE
          SET source_code=EXCLUDED.source_code,
              source_address_hash=EXCLUDED.source_address_hash,
              status=EXCLUDED.status,
              attempt_count=housing_complex_geocode_status.attempt_count + 1,
              matched_address_key=EXCLUDED.matched_address_key,
              last_error_code=EXCLUDED.last_error_code,
              last_attempted_at=EXCLUDED.last_attempted_at,
              retry_after=EXCLUDED.retry_after
        """,
        (
            candidate["complex_id"],
            _address_hash(candidate),
            status,
            matched_address_key,
            last_error_code,
            observed_at,
            retry_after,
        ),
    )


def _response_rows(payload: dict, endpoint: str) -> list[dict]:
    results = payload.get("results")
    if not isinstance(results, dict):
        raise JusoApiError(endpoint, "RESULTS_MISSING")
    common = results.get("common")
    if not isinstance(common, dict):
        raise JusoApiError(endpoint, "COMMON_MISSING")
    code = str(common.get("errorCode") or "")
    if code != "0":
        raise JusoApiError(endpoint, code or "UNKNOWN")
    rows = results.get("juso") or []
    if isinstance(rows, dict):
        rows = [rows]
    if not isinstance(rows, list):
        raise JusoApiError(endpoint, "ROWS_INVALID")
    return [row for row in rows if isinstance(row, dict)]


def _address_key(row: dict) -> tuple[str, str, str, str, str]:
    return tuple(
        _required(row, field)
        for field in ("admCd", "rnMgtSn", "udrtYn", "buldMnnm", "buldSlno")
    )


def _address_hash(candidate: dict) -> str:
    value = f"{candidate['pnu']}|{candidate['exact_address']}"
    return hashlib.sha256(value.encode()).hexdigest()


def _payload_hash(row: dict) -> str:
    canonical = json.dumps(row, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode()).hexdigest()


def _coordinate_value(value: object, label: str) -> Decimal:
    text = _text(value)
    try:
        parsed = Decimal(text or "")
    except InvalidOperation as exc:
        raise ValueError(f"INVALID_{label}") from exc
    if not parsed.is_finite():
        raise ValueError(f"INVALID_{label}")
    return parsed


def _required(row: dict, field: str) -> str:
    value = _text(row.get(field))
    if value is None:
        raise ValueError(f"JUSO_{field.upper()}_MISSING")
    return value


def _text(value: object) -> str | None:
    if value is None:
        return None
    text = str(value).strip()
    return text or None


def _search_keyword(exact_address: str) -> str:
    keyword = re.sub(r"\s*번지(?:\s+일원)?\s*$", "", exact_address).strip()
    return re.sub(r"\s+일원\s*$", "", keyword).strip()


def _wait_for_coordinate_request_slot() -> None:
    global _coord_next_request_at
    with _coord_rate_lock:
        delay = _coord_next_request_at - time.monotonic()
        if delay > 0:
            time.sleep(delay)
        _coord_next_request_at = time.monotonic() + _COORD_REQUEST_INTERVAL_SECONDS
