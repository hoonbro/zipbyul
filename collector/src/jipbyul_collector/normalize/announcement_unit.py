"""announcement_unit 정규화 + upsert (주택형별 분양가). 안전마진 §3.

필드 키와 무관한 DB 적재 계층. 어댑터가 청약홈 Mdl 응답을 내부 dict
(house_type / area_m2 / supply_count / supply_amount_manwon)로 변환해 넘긴다.
"""
import logging

from ..common.db import get_conn
from .announcement import _make_hash

logger = logging.getLogger(__name__)


def _append_revision_if_changed(conn, announcement_id: int, unit_id: int) -> None:
    conn.execute(
        """
        WITH latest AS (
            SELECT *
            FROM announcement_unit_revision
            WHERE announcement_unit_id = %s
            ORDER BY revision_no DESC
            LIMIT 1
        )
        INSERT INTO announcement_unit_revision
            (announcement_id, announcement_unit_id, revision_no, house_type,
             exclusive_area_m2, supply_count, known_at,
             supersedes_revision_id, revision_action)
        SELECT
            unit.announcement_id, unit.id,
            COALESCE(latest.revision_no, 0) + 1,
            unit.house_type, unit.area_m2, unit.supply_count,
            now(), latest.id, 'UPSERT'
        FROM announcement_unit unit
        LEFT JOIN latest ON true
        WHERE unit.id = %s
          AND unit.announcement_id = %s
          AND (
            latest.id IS NULL
            OR ROW(latest.house_type, latest.exclusive_area_m2, latest.supply_count)
               IS DISTINCT FROM
               ROW(unit.house_type, unit.area_m2, unit.supply_count)
          )
        """,
        (unit_id, unit_id, announcement_id),
    )


def upsert_units(source_code: str, source_ref_id: str, units: list[dict]) -> int:
    """공고(dedup_hash로 조회)에 주택형 단위를 멱등 upsert. 반환 = 처리 행수.

    units: [{house_type, area_m2, supply_count, supply_amount_manwon}, ...]
    """
    if not units:
        return 0

    ann_hash = _make_hash(source_code, source_ref_id)
    with get_conn() as conn:
        row = conn.execute(
            "SELECT id FROM housing_announcements WHERE dedup_hash = %s",
            (ann_hash,),
        ).fetchone()
        if not row:
            logger.warning("[%s] 주택형 적재 대상 공고 없음 (ref=%s)", source_code, source_ref_id)
            return 0
        ann_id = row["id"]

        count = 0
        for u in units:
            dedup_hash = _make_hash(ann_id, u.get("house_type"), u.get("area_m2"))
            unit_row = conn.execute(
                """
                INSERT INTO announcement_unit
                    (announcement_id, house_type, area_m2,
                     supply_count, supply_amount_manwon, dedup_hash)
                VALUES (%s, %s, %s, %s, %s, %s)
                ON CONFLICT (dedup_hash) DO UPDATE
                    SET supply_count         = EXCLUDED.supply_count,
                        supply_amount_manwon = EXCLUDED.supply_amount_manwon,
                        collected_at         = now()
                RETURNING id
                """,
                (
                    ann_id,
                    u.get("house_type"),
                    u.get("area_m2"),
                    u.get("supply_count"),
                    u.get("supply_amount_manwon"),
                    dedup_hash,
                ),
            ).fetchone()
            _append_revision_if_changed(conn, ann_id, unit_row["id"])
            count += 1
        return count
