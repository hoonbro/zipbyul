"""Phase 2 SHADOW 공고별 독립 batch 실행."""

from __future__ import annotations

import logging
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta
from zoneinfo import ZoneInfo

from ..common.db import get_conn
from .shadow_loader import evaluate_completed_ownership_shadow

logger = logging.getLogger(__name__)
SEOUL = ZoneInfo("Asia/Seoul")


@dataclass(frozen=True)
class ShadowBatchResult:
    attempted_count: int
    completed_count: int
    failed_count: int


def run_completed_ownership_shadow_batch(
    *, calculation_date: date | None = None, batch_size: int = 20
) -> ShadowBatchResult:
    calculation_date = calculation_date or datetime.now(SEOUL).date()
    calculation_end = datetime.combine(
        calculation_date + timedelta(days=1), time.min, tzinfo=SEOUL
    )
    with get_conn() as conn:
        rows = conn.execute(
            """
            WITH latest_classification AS (
                SELECT DISTINCT ON (announcement_id)
                       announcement_id, property_interest, occupancy_state
                FROM housing_announcement_classification_revision
                WHERE known_at < %s
                ORDER BY announcement_id, known_at DESC, id DESC
            )
            SELECT classification.announcement_id
            FROM latest_classification classification
            WHERE classification.property_interest='COMPLETED_OWNERSHIP'
              AND classification.occupancy_state='POST_OCCUPANCY'
              AND NOT EXISTS (
                  SELECT 1
                  FROM margin_evaluation_publication_current current
                  JOIN margin_evaluation_publication publication
                    ON publication.id=current.publication_id
                  JOIN margin_evaluation_announcement evaluation
                    ON evaluation.id=publication.evaluation_announcement_id
                  JOIN margin_evaluation_batch batch
                    ON batch.id=evaluation.evaluation_batch_id
                  WHERE current.announcement_id=classification.announcement_id
                    AND current.publication_scope='SHADOW'
                    AND batch.calculation_date=%s
              )
            ORDER BY classification.announcement_id
            LIMIT %s
            """,
            (calculation_end, calculation_date, max(batch_size, 1)),
        ).fetchall()

    completed = 0
    failed = 0
    for row in rows:
        announcement_id = row["announcement_id"]
        try:
            with get_conn() as conn:
                evaluate_completed_ownership_shadow(
                    conn,
                    announcement_id=announcement_id,
                    calculation_date=calculation_date,
                )
            completed += 1
        except Exception as exc:  # noqa: BLE001 - 공고 실패를 다음 공고와 격리
            failed += 1
            logger.error(
                "안전마진 SHADOW 공고 실패 announcement_id=%s error_code=%s",
                announcement_id,
                type(exc).__name__.upper(),
            )
    return ShadowBatchResult(len(rows), completed, failed)
