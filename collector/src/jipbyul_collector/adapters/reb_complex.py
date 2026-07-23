"""한국부동산원 공동주택 단지 식별정보 adapter."""

from __future__ import annotations

import logging
from datetime import datetime, timezone

from ..common.db import get_conn
from ..common.settings import SERVICE_KEY
from ..normalize.phase1_identity import (
    refresh_project_complex_candidates,
    upsert_official_complex,
)
from .base import BaseAdapter, CollectResult

logger = logging.getLogger(__name__)

_URL = "https://api.odcloud.kr/api/AptIdInfoSvc/v1/getAptInfo"
_PAGE_SIZE = 1000


class RebComplexIdentityAdapter(BaseAdapter):
    source_code = "REB_COMPLEX_IDENTITY"

    def run(self) -> int:
        observed_at = datetime.now(timezone.utc)
        rows, pages = self._fetch_all()
        metrics = {
            "source": self.source_code,
            "scope": "서울",
            "source_rows": len(rows),
            "accepted_rows": 0,
            "canonical_created": 0,
            "alias_revisions_appended": 0,
            "complex_revisions_appended": 0,
            "legacy_links": 0,
            "identity_conflicts": 0,
            "missing_address": 0,
            "missing_bjd": 0,
            "missing_approval_date": 0,
            "missing_household_count": 0,
            # 공식 getAptInfo schema에는 좌표가 없다.
            "missing_coordinates": 0,
            "crosswalk_candidates_created": 0,
        }

        with get_conn() as conn:
            for page in pages:
                self.save_raw(conn, page)
            for item in rows:
                result = upsert_official_complex(conn, item, known_at=observed_at)
                if not result["accepted"]:
                    metrics["identity_conflicts"] += int(
                        result["reason"] == "SOURCE_ALIAS_CONFLICT"
                    )
                    metrics["missing_address"] += int(result.get("missing_address", False))
                    metrics["missing_bjd"] += int(result.get("missing_bjd", False))
                    continue
                metrics["accepted_rows"] += 1
                metrics["canonical_created"] += int(result["canonical_created"])
                metrics["alias_revisions_appended"] += int(result["alias_appended"])
                metrics["complex_revisions_appended"] += int(result["revision_appended"])
                metrics["legacy_links"] += int(result["legacy_linked"])
                metrics["identity_conflicts"] += int(result["legacy_conflict"])
                metrics["missing_approval_date"] += int(result["missing_approval_date"])
                metrics["missing_household_count"] += int(result["missing_household_count"])
                metrics["missing_coordinates"] += int(result["missing_coordinates"])
            metrics["crosswalk_candidates_created"] = refresh_project_complex_candidates(
                conn, observed_at=observed_at
            )

        excluded = len(rows) - metrics["accepted_rows"]
        self.record_collect_result(
            CollectResult.build(
                attempted_count=1,
                fetched_count=len(rows),
                succeeded_count=1,
                failed_count=0,
                new_count=metrics["canonical_created"],
                excluded_count=excluded,
                details=metrics,
            )
        )
        logger.info(
            "[REB_COMPLEX] 원천 %d건, 수용 %d건, canonical 신규 %d건, 충돌 %d건",
            len(rows),
            metrics["accepted_rows"],
            metrics["canonical_created"],
            metrics["identity_conflicts"],
        )
        return metrics["canonical_created"]

    def _fetch_all(self) -> tuple[list[dict], list[dict]]:
        rows: list[dict] = []
        raw_pages: list[dict] = []
        page = 1
        while True:
            response = self.client.get(
                _URL,
                params={
                    "serviceKey": SERVICE_KEY,
                    "page": page,
                    "perPage": _PAGE_SIZE,
                    "returnType": "JSON",
                    "cond[ADRES::LIKE]": "서울",
                },
                timeout=30,
            )
            response.raise_for_status()
            payload = response.json()
            batch = payload.get("data")
            if not isinstance(batch, list):
                raise ValueError("REB_COMPLEX_DATA_MISSING")
            rows.extend(item for item in batch if isinstance(item, dict))
            raw_pages.append(
                {
                    "request": {"scope": "서울", "page": page, "perPage": _PAGE_SIZE},
                    "response": payload,
                }
            )
            total = int(payload.get("matchCount") or payload.get("totalCount") or len(rows))
            if page * _PAGE_SIZE >= total or len(batch) < _PAGE_SIZE:
                break
            page += 1
        return rows, raw_pages
