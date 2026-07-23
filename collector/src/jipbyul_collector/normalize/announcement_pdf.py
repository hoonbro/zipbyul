"""메모리에서 추출한 모집공고 PDF 후보와 provenance metadata를 기록한다."""

from __future__ import annotations

import hashlib
import json
from datetime import datetime, timezone

from psycopg.types.json import Jsonb

from ..extract.announcement_pdf import EXTRACTOR_VERSION, AnnouncementPdfExtraction
from .announcement import _make_hash


def persist_transient_extraction(
    conn,
    *,
    announcement_id: int,
    source_url: str,
    content_hash: str,
    byte_size: int,
    extraction: AnnouncementPdfExtraction,
    known_at: datetime | None = None,
) -> None:
    """PDF bytes 없이 해시·추출 결과와 UNVERIFIED 후보만 멱등 기록한다."""
    now = known_at or datetime.now(timezone.utc)
    payload = extraction.as_json()
    status = "EXTRACTED" if extraction.price_tiers else "PARTIAL"
    inserted = conn.execute(
        """
        INSERT INTO announcement_pdf_extraction_revision
            (announcement_id, source_artifact_id, extractor_version,
             extraction_status, extracted_payload, known_at,
             content_hash, byte_size, media_type, source_url)
        VALUES (%s, NULL, %s, %s, %s, %s, %s, %s, 'application/pdf', %s)
        ON CONFLICT (announcement_id, content_hash, extractor_version) DO NOTHING
        RETURNING id
        """,
        (
            announcement_id,
            EXTRACTOR_VERSION,
            status,
            Jsonb(payload),
            now,
            content_hash,
            byte_size,
            source_url,
        ),
    ).fetchone()
    if inserted is not None:
        _persist_price_candidates(
            conn,
            announcement_id,
            content_hash,
            extraction,
            now,
        )


def record_transient_extraction_failure(
    conn,
    *,
    announcement_id: int,
    source_url: str,
    content_hash: str,
    byte_size: int,
    error_code: str,
    known_at: datetime | None = None,
) -> None:
    conn.execute(
        """
        INSERT INTO announcement_pdf_extraction_revision
            (announcement_id, source_artifact_id, extractor_version,
             extraction_status, extracted_payload, error_code, known_at,
             content_hash, byte_size, media_type, source_url)
        VALUES (%s, NULL, %s, 'FAILED', '{}'::jsonb, %s, %s,
                %s, %s, 'application/pdf', %s)
        ON CONFLICT (announcement_id, content_hash, extractor_version) DO NOTHING
        """,
        (
            announcement_id,
            EXTRACTOR_VERSION,
            error_code[:80],
            known_at or datetime.now(timezone.utc),
            content_hash,
            byte_size,
            source_url,
        ),
    )


def _persist_price_candidates(
    conn,
    announcement_id: int,
    content_hash: str,
    extraction: AnnouncementPdfExtraction,
    known_at: datetime,
) -> None:
    units = conn.execute(
        "SELECT id, house_type FROM announcement_unit WHERE announcement_id=%s",
        (announcement_id,),
    ).fetchall()
    by_type = {_normalize_house_type(row["house_type"]): row["id"] for row in units}
    tiers_by_unit: dict[int, list] = {}
    for tier in extraction.price_tiers:
        unit_id = by_type.get(_normalize_house_type(tier.house_type))
        if unit_id is None:
            continue
        tiers_by_unit.setdefault(unit_id, []).append(tier)
        row_payload = {
            "houseType": tier.house_type,
            "priceManwon": tier.price_manwon,
            "availableCount": tier.available_count,
            "buildingDong": tier.building_dong,
            "floorMin": tier.floor_min,
            "floorMax": tier.floor_max,
            "requiredFixedOptionManwon": tier.required_fixed_option_manwon,
            "evidence": tier.evidence,
        }
        row_hash = hashlib.sha256(
            json.dumps(row_payload, ensure_ascii=False, sort_keys=True).encode()
        ).hexdigest()
        source_tier_key = _make_hash(
            tier.house_type, tier.building_dong, tier.floor_min, tier.floor_max
        )[:200]
        latest = conn.execute(
            """
            SELECT id, source_row_hash FROM announcement_unit_price_tier_revision
            WHERE announcement_unit_id=%s AND source_tier_key=%s
            ORDER BY known_at DESC, id DESC LIMIT 1
            """,
            (unit_id, source_tier_key),
        ).fetchone()
        if latest is not None and latest["source_row_hash"] == row_hash:
            continue
        option = tier.required_fixed_option_manwon
        comparison = tier.price_manwon + option if option is not None else None
        conn.execute(
            """
            INSERT INTO announcement_unit_price_tier_revision
                (announcement_id, announcement_unit_id, source_tier_key,
                 price_manwon, required_fixed_option_manwon, comparison_cost_manwon,
                 available_count, floor_min, floor_max, building_dong,
                 source_attachment_ref, source_row_hash, known_at,
                 supersedes_revision_id, revision_action, source_artifact_id,
                 dedup_hash, extraction_confidence, review_status)
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s,
                    %s, %s, %s, %s, 'UPSERT', NULL, %s, %s, 'UNVERIFIED')
            """,
            (
                announcement_id,
                unit_id,
                source_tier_key,
                tier.price_manwon,
                option,
                comparison,
                tier.available_count,
                tier.floor_min,
                tier.floor_max,
                tier.building_dong,
                f"sha256:{content_hash}",
                row_hash,
                known_at,
                latest["id"] if latest else None,
                _make_hash(content_hash, unit_id, row_hash),
                0.75 if option is not None else 0.65,
            ),
        )

    for unit_id, tiers in tiers_by_unit.items():
        prices = [tier.price_manwon for tier in tiers]
        all_options_known = all(tier.required_fixed_option_manwon is not None for tier in tiers)
        upper = max(
            tier.price_manwon + (tier.required_fixed_option_manwon or 0) for tier in tiers
        )
        source_hash = hashlib.sha256(json.dumps(sorted(prices)).encode()).hexdigest()
        conn.execute(
            """
            INSERT INTO announcement_unit_cost_coverage_revision
                (announcement_id, announcement_unit_id, price_range_coverage,
                 supply_cost_coverage, cost_upper_bound_manwon,
                 cost_upper_bound_method, cost_upper_bound_verified,
                 source_artifact_id, source_row_hash, review_status, known_at)
            VALUES (%s, %s, %s, %s, %s, 'ALL_TIER_MAX', false,
                    NULL, %s, 'UNVERIFIED', %s)
            """,
            (
                announcement_id,
                unit_id,
                "RANGE_ONLY" if len(tiers) > 1 else "TOP_ONLY",
                "SUPPLY_PLUS_REQUIRED_OPTIONS" if all_options_known else "BASE_SUPPLY_ONLY",
                upper,
                source_hash,
                known_at,
            ),
        )


def _normalize_house_type(value: str | None) -> str:
    return (value or "").strip().upper().lstrip("0")
