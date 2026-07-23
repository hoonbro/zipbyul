"""market_index_snapshots upsert + 선택적 MARKET_INDEX_UPDATED 이벤트."""
import logging
from datetime import datetime, timezone
from decimal import Decimal

logger = logging.getLogger(__name__)

_BAND_MAP = {
    lambda v: v < 95:  "하락전망우세",
    lambda v: v > 105: "상승전망우세",
}


def _band(value: float | Decimal) -> str:
    if value < 95:
        return "하락전망우세"
    if value > 105:
        return "상승전망우세"
    return "중립"


def _append_revision(
    conn,
    snapshot_id: int,
    *,
    known_at: datetime,
    published_at: datetime | None,
    source_payload_hash: str | None,
) -> None:
    conn.execute(
        """
        WITH latest AS (
            SELECT
                revision.id, revision.revision_no,
                revision.first_seen_at
            FROM market_index_revision revision
            JOIN market_index_snapshots snapshot
              ON snapshot.index_code = revision.index_code
             AND snapshot.base_month = revision.base_month
            WHERE snapshot.id = %s
            ORDER BY revision.revision_no DESC
            LIMIT 1
        )
        INSERT INTO market_index_revision
            (index_code, base_month, revision_no, value,
             published_at, first_seen_at, known_at, supersedes_revision_id,
             source_payload_hash)
        SELECT
            snapshot.index_code, snapshot.base_month,
            COALESCE(latest.revision_no, 0) + 1,
            snapshot.value,
            %s,
            COALESCE(latest.first_seen_at, snapshot.collected_at),
            %s, latest.id, %s
        FROM market_index_snapshots snapshot
        LEFT JOIN latest ON true
        WHERE snapshot.id = %s
        """,
        (
            snapshot_id,
            published_at,
            known_at,
            source_payload_hash,
            snapshot_id,
        ),
    )


def upsert_snapshot(
    conn,
    index_code: str,
    base_month: str,   # YYYY-MM
    value: float | Decimal,
    emitter,
    emit_event: bool = True,
    observed_at: datetime | None = None,
    published_at: datetime | None = None,
    source_payload_hash: str | None = None,
) -> bool:
    """신규 snapshot 여부를 반환한다. BASE_RATE는 통계값이므로 이벤트를 발행하지 않는다."""
    collected_at = observed_at or datetime.now(timezone.utc)
    revision_known_at = published_at or collected_at
    is_rate = index_code == "BASE_RATE"
    is_csi = index_code == "HOUSE_PRICE_OUTLOOK_SEOUL_CSI"
    band = _band(value) if is_csi else None

    row = conn.execute(
        """
        INSERT INTO market_index_snapshots
            (index_code, base_month, value, band, collected_at)
        VALUES (%s, %s, %s, %s, %s)
        ON CONFLICT (index_code, base_month) DO UPDATE
            SET value = EXCLUDED.value,
                band = EXCLUDED.band,
                collected_at = EXCLUDED.collected_at
        WHERE ROW(market_index_snapshots.value, market_index_snapshots.band)
              IS DISTINCT FROM ROW(EXCLUDED.value, EXCLUDED.band)
        RETURNING id, (xmax = 0) AS is_insert
        """,
        (index_code, base_month, value, band, collected_at),
    ).fetchone()

    if row is None:
        return False

    is_insert = row["is_insert"]
    snap_id   = row["id"]
    _append_revision(
        conn,
        snap_id,
        known_at=revision_known_at,
        published_at=published_at,
        source_payload_hash=source_payload_hash,
    )

    if is_insert and emit_event and not is_rate:
        emitter(conn, "MARKET_INDEX_UPDATED", "MARKET_INDEX", snap_id,
                "서울", None, 1, f"CSI:{base_month}:{value}")

    return is_insert
