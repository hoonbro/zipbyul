"""공고의 복수 지역·일정·임대 공급정보·첨부파일 정규화."""

from __future__ import annotations

from psycopg.types.json import Jsonb

from ..common.db import get_conn
from ..contract_enums import (
    ANNOUNCEMENT_SCHEDULE_TYPES,
    PRESENTATION_TYPES,
    RECRUITMENT_TYPES,
    require_contract_value,
)
from .announcement import _make_hash


def replace_announcement_detail(
    source_code: str,
    source_ref_id: str,
    *,
    presentation_type: str,
    recruitment_type: str | None,
    target_groups: list[str],
    published_date: str | None,
    notice_status: str | None,
    regions: list[dict],
    schedules: list[dict],
    sites: list[dict],
    attachments: list[dict],
    eligibilities: list[dict] | None = None,
) -> None:
    """한 공고의 상세 하위 데이터를 원천 응답 기준으로 교체한다."""
    require_contract_value("presentation_type", presentation_type, PRESENTATION_TYPES)
    require_contract_value("recruitment_type", recruitment_type, RECRUITMENT_TYPES)
    for schedule in schedules:
        require_contract_value(
            "announcement_schedule_type",
            schedule.get("schedule_type"),
            ANNOUNCEMENT_SCHEDULE_TYPES,
        )
    with get_conn() as conn:
        ann = conn.execute(
            """
            UPDATE housing_announcements
            SET presentation_type=%s,
                recruitment_type=%s,
                target_groups=%s,
                published_date=%s,
                notice_status=%s,
                is_displayable=true,
                updated_at=now()
            WHERE source_code=%s AND source_ref_id=%s
            RETURNING id
            """,
            (
                presentation_type,
                recruitment_type,
                target_groups,
                published_date or None,
                notice_status,
                source_code,
                source_ref_id,
            ),
        ).fetchone()
        if ann is None:
            return
        ann_id = ann["id"]

        for table in (
            "announcement_region",
            "announcement_schedule",
            "announcement_site",
            "announcement_attachment",
            "announcement_eligibility",
        ):
            conn.execute(f"DELETE FROM {table} WHERE announcement_id=%s", (ann_id,))

        for index, region in enumerate(regions):
            conn.execute(
                """
                INSERT INTO announcement_region
                    (announcement_id, sido_name, gu_name, is_primary)
                VALUES (%s, %s, %s, %s)
                ON CONFLICT (announcement_id, gu_name) DO NOTHING
                """,
                (ann_id, region.get("sido_name"), region["gu_name"], index == 0),
            )

        for schedule in schedules:
            conn.execute(
                """
                INSERT INTO announcement_schedule
                    (announcement_id, announcement_schedule_type, starts_at, ends_at, label)
                VALUES (%s, %s, %s, %s, %s)
                ON CONFLICT (announcement_id, announcement_schedule_type) DO UPDATE SET
                    starts_at=EXCLUDED.starts_at, ends_at=EXCLUDED.ends_at, label=EXCLUDED.label
                """,
                (
                    ann_id,
                    schedule["schedule_type"],
                    schedule.get("starts_at"),
                    schedule.get("ends_at"),
                    schedule.get("label"),
                ),
            )
        for site in sites:
            site_hash = _make_hash(
                ann_id,
                site.get("source_site_ref"),
                site.get("name"),
                site.get("address"),
            )
            site_row = conn.execute(
                """
                INSERT INTO announcement_site
                    (announcement_id, source_site_ref, site_kind, name, address,
                     gu_name, dong_name, dedup_hash)
                VALUES (%s, %s, %s, %s, %s, %s, %s, %s)
                RETURNING id
                """,
                (
                    ann_id,
                    site.get("source_site_ref"),
                    site.get("site_kind", "COMPLEX"),
                    site.get("name"),
                    site.get("address"),
                    site.get("gu_name"),
                    site.get("dong_name"),
                    site_hash,
                ),
            ).fetchone()
            for offering in site.get("offerings", []):
                offering_hash = _make_hash(
                    site_row["id"],
                    offering.get("target_group"),
                    offering.get("house_type"),
                    offering.get("area_m2"),
                )
                conn.execute(
                    """
                    INSERT INTO announcement_offering
                        (site_id, target_group, house_type, area_m2, total_count,
                         supply_count, waitlist_count, deposit_min_won, deposit_max_won,
                         monthly_rent_min_won, monthly_rent_max_won, terms_text, dedup_hash)
                    VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
                    """,
                    (
                        site_row["id"],
                        offering.get("target_group"),
                        offering.get("house_type"),
                        offering.get("area_m2"),
                        offering.get("total_count"),
                        offering.get("supply_count"),
                        offering.get("waitlist_count"),
                        offering.get("deposit_min_won"),
                        offering.get("deposit_max_won"),
                        offering.get("monthly_rent_min_won"),
                        offering.get("monthly_rent_max_won"),
                        offering.get("terms_text"),
                        offering_hash,
                    ),
                )

        for attachment in attachments:
            conn.execute(
                """
                INSERT INTO announcement_attachment
                    (announcement_id, file_type, file_name, file_url, dedup_hash)
                VALUES (%s, %s, %s, %s, %s)
                """,
                (
                    ann_id,
                    attachment.get("file_type"),
                    attachment["file_name"],
                    attachment["file_url"],
                    _make_hash(ann_id, attachment["file_url"]),
                ),
            )

        for eligibility in eligibilities or []:
            rules = eligibility.get("rules") or {}
            conn.execute(
                """
                INSERT INTO announcement_eligibility
                    (announcement_id, target_group, priority_rank, rules_json, note, dedup_hash)
                VALUES (%s, %s, %s, %s, %s, %s)
                """,
                (
                    ann_id,
                    eligibility.get("target_group"),
                    eligibility.get("priority_rank"),
                    Jsonb(rules),
                    eligibility.get("note"),
                    _make_hash(
                        ann_id,
                        eligibility.get("target_group"),
                        eligibility.get("priority_rank"),
                        rules,
                    ),
                ),
            )
