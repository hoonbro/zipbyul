"""housing_announcements 정규화 + upsert + domain_event 발행."""
import hashlib
import logging
from datetime import date, datetime, time, timedelta
from zoneinfo import ZoneInfo

from ..common.db import get_conn
from ..contract_enums import EVENT_TYPES, SUPPLY_TYPES, require_contract_value
from .calendar import sync_announcement_calendar

logger = logging.getLogger(__name__)
KST = ZoneInfo("Asia/Seoul")

# base_score (기획안 6-1)
_SCORE = {
    "ANNOUNCEMENT_NEW":     2,
    "APPLICATION_START":    2,
    "WINNER_ANNOUNCEMENT":  1,
    "CONTRACT":             1,
    "DOCUMENT_SUBMIT":      1,
}

_DEADLINE_MILESTONES = {
    "D3": (3, 2),
    "D1": (1, 3),
    "D0": (0, 4),
}


def _parse_date(val: str | None) -> date | None:
    if not val:
        return None
    for fmt in ("%Y-%m-%d", "%Y%m%d", "%Y.%m.%d"):
        try:
            return datetime.strptime(val.strip(), fmt).date()
        except ValueError:
            continue
    return None


def _make_hash(*parts) -> str:
    raw = "|".join(str(p) for p in parts)
    return hashlib.sha256(raw.encode()).hexdigest()


def _property_type(source_code: str) -> str:
    if source_code in {"APPLYHOME_APT", "APPLYHOME_UNRANKED"}:
        return "APARTMENT"
    return "UNKNOWN"


def _notification_time(day: date) -> datetime:
    """예약 알림 시각은 DB 세션 timezone과 무관하게 KST 09:00으로 고정한다."""
    return datetime.combine(day, time(9, 0), tzinfo=KST)


def upsert_scheduled_event(
    conn,
    *,
    event_type: str,
    ref_type: str,
    ref_id: int,
    gu_name: str | None,
    bjd_code: str | None,
    base_score: int,
    milestone: str,
    schedule_date: date | None,
    cutoff: date,
    enabled: bool = True,
) -> None:
    """안정적인 business key로 예약 event 일정·취소 상태를 갱신한다."""
    require_contract_value("event_type", event_type, EVENT_TYPES)
    if not enabled:
        return

    dedup_hash = _make_hash(ref_type, ref_id, event_type, milestone)
    scheduled_at = _notification_time(schedule_date) if schedule_date is not None else None
    valid_future = schedule_date is not None and schedule_date >= cutoff

    # PR7 이전 writer가 만든 milestone 없는 미전송 예약은 새 key와 중복되지 않게 닫는다.
    conn.execute(
        """
        UPDATE domain_event
        SET status='CANCELLED', cancelled_at=now(), cancel_reason='MILESTONE_KEY_REPLACED',
            terminal_at=now(), claim_token=NULL, claimed_by=NULL, claimed_at=NULL,
            lease_expires_at=NULL, next_attempt_at=NULL
        WHERE ref_type=%s AND ref_id=%s AND event_type=%s AND milestone IS NULL
          AND status IN ('NEW', 'CLAIMED')
        """,
        (ref_type, ref_id, event_type),
    )

    row = conn.execute(
        """
        SELECT id, status, scheduled_at, gu_name, bjd_code, base_score, cancelled_at
        FROM domain_event
        WHERE dedup_hash=%s
        FOR UPDATE
        """,
        (dedup_hash,),
    ).fetchone()

    if row is None:
        if valid_future:
            conn.execute(
                """
                INSERT INTO domain_event
                    (event_type, ref_type, ref_id, gu_name, bjd_code, base_score,
                     dedup_hash, milestone, scheduled_at)
                VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s)
                ON CONFLICT (dedup_hash) DO NOTHING
                """,
                (
                    event_type, ref_type, ref_id, gu_name, bjd_code, base_score,
                    dedup_hash, milestone, scheduled_at,
                ),
            )
        return

    event_id = row["id"]
    status = row["status"]
    schedule_changed = scheduled_at is not None and row["scheduled_at"] != scheduled_at
    metadata_changed = (
        row["gu_name"] != gu_name
        or row["bjd_code"] != bjd_code
        or row["base_score"] != base_score
    )

    if not valid_future:
        if status in ("NEW", "CLAIMED"):
            conn.execute(
                """
                UPDATE domain_event
                SET status='CANCELLED', cancelled_at=now(), cancel_reason=%s,
                    terminal_at=now(), claim_token=NULL, claimed_by=NULL, claimed_at=NULL,
                    lease_expires_at=NULL, next_attempt_at=NULL
                WHERE id=%s
                """,
                ("SCHEDULE_REMOVED" if schedule_date is None else "SCHEDULE_PAST", event_id),
            )
        elif status == "FAILED":
            conn.execute(
                """
                UPDATE domain_event
                SET scheduled_at=COALESCE(%s, scheduled_at), cancelled_at=now(),
                    cancel_reason=%s,
                    schedule_revision_count=schedule_revision_count+1,
                    last_schedule_revision_at=now()
                WHERE id=%s
                """,
                (
                    scheduled_at,
                    "SCHEDULE_REMOVED" if schedule_date is None else "SCHEDULE_PAST",
                    event_id,
                ),
            )
        elif status == "DONE":
            conn.execute(
                """
                UPDATE domain_event
                SET cancelled_at=now(), cancel_reason=%s,
                    schedule_revision_count=schedule_revision_count+1,
                    last_schedule_revision_at=now()
                WHERE id=%s
                """,
                (
                    "SCHEDULE_REMOVED" if schedule_date is None else "SCHEDULE_PAST",
                    event_id,
                ),
            )
        return

    if status == "CANCELLED":
        conn.execute(
            """
            UPDATE domain_event
            SET status='NEW', scheduled_at=%s, gu_name=%s, bjd_code=%s, base_score=%s,
                cancelled_at=NULL, cancel_reason=NULL, terminal_at=NULL, retry_count=0,
                next_attempt_at=NULL, last_error_code=NULL,
                schedule_revision_count=schedule_revision_count+1,
                last_schedule_revision_at=now()
            WHERE id=%s
            """,
            (scheduled_at, gu_name, bjd_code, base_score, event_id),
        )
    elif status == "NEW" and (schedule_changed or metadata_changed):
        conn.execute(
            """
            UPDATE domain_event
            SET scheduled_at=%s, gu_name=%s, bjd_code=%s, base_score=%s,
                cancelled_at=NULL, cancel_reason=NULL,
                schedule_revision_count=schedule_revision_count+%s,
                last_schedule_revision_at=CASE WHEN %s=1 THEN now()
                                               ELSE last_schedule_revision_at END
            WHERE id=%s
            """,
            (
                scheduled_at, gu_name, bjd_code, base_score,
                int(schedule_changed), int(schedule_changed), event_id,
            ),
        )
    elif status == "CLAIMED" and (schedule_changed or metadata_changed):
        # 일정 updater가 먼저 잠그면 이전 claim token을 무효화해 fan-out을 막는다.
        conn.execute(
            """
            UPDATE domain_event
            SET status='NEW', scheduled_at=%s, gu_name=%s, bjd_code=%s, base_score=%s,
                claim_token=NULL, claimed_by=NULL, claimed_at=NULL, lease_expires_at=NULL,
                next_attempt_at=NULL, schedule_revision_count=schedule_revision_count+%s,
                last_schedule_revision_at=CASE WHEN %s=1 THEN now()
                                               ELSE last_schedule_revision_at END
            WHERE id=%s
            """,
            (
                scheduled_at, gu_name, bjd_code, base_score,
                int(schedule_changed), int(schedule_changed), event_id,
            ),
        )
    elif status == "FAILED" and (
        schedule_changed or metadata_changed or row["cancelled_at"] is not None
    ):
        conn.execute(
            """
            UPDATE domain_event
            SET scheduled_at=%s, gu_name=%s, bjd_code=%s, base_score=%s,
                cancelled_at=NULL, cancel_reason=NULL,
                schedule_revision_count=schedule_revision_count+%s,
                last_schedule_revision_at=CASE WHEN %s=1 THEN now()
                                               ELSE last_schedule_revision_at END
            WHERE id=%s
            """,
            (
                scheduled_at, gu_name, bjd_code, base_score,
                int(schedule_changed), int(schedule_changed), event_id,
            ),
        )
    elif status == "DONE" and schedule_changed:
        # 이미 전달한 event는 재오픈하지 않고 정정 지표만 남긴다.
        conn.execute(
            """
            UPDATE domain_event
            SET schedule_revision_count=schedule_revision_count+1,
                last_schedule_revision_at=now()
            WHERE id=%s
            """,
            (event_id,),
        )


def upsert_announcement(
    source_code: str,
    source_ref_id: str,
    pblanc_no: str | None,
    title: str,
    supply_type: str,
    gu_name: str | None,
    bjd_code: str | None,
    apply_start: str | None,
    apply_end: str | None,
    winner_date: str | None,
    contract_date: str | None,
    source_url: str | None,
    summary_json: dict,
    emitter,  # BaseAdapter.emit_event
    price_cap_yn: bool | None = None,  # 분양가상한제 (로또 단서). 안전마진 §2-1
    dong_name: str | None = None,      # 주소 파싱 법정동 (동 단위 매칭, V10)
    complex_norm: str | None = None,   # 정규화 단지명 (무순위 같은-단지 매칭, V10)
    emit_events: bool = True,
    event_cutoff: date | None = None,
) -> bool:
    """
    Returns True if this was a new INSERT (→ ANNOUNCEMENT_NEW 이벤트 발행).
    """
    require_contract_value("supply_type", supply_type, SUPPLY_TYPES)
    dedup_hash = _make_hash(source_code, source_ref_id)
    property_type = _property_type(source_code)

    apply_start_d  = _parse_date(apply_start)
    apply_end_d    = _parse_date(apply_end)
    if apply_start_d is not None and apply_end_d is not None and apply_start_d > apply_end_d:
        logger.warning(
            "공고 접수일 역전 보정 source=%s ref=%s start=%s end=%s",
            source_code, source_ref_id, apply_start_d, apply_end_d,
        )
        apply_start_d = None
    winner_d       = _parse_date(winner_date)
    contract_d     = _parse_date(contract_date)

    from psycopg.types.json import Jsonb

    with get_conn() as conn:
        row = conn.execute(
            """
            INSERT INTO housing_announcements
                (source_code, source_ref_id, pblanc_no, title, supply_type,
                 gu_name, bjd_code, apply_start, apply_end,
                 winner_announce_date, contract_date,
                 source_url, summary_json, price_cap_yn,
                 dong_name, complex_norm, dedup_hash, property_type)
            VALUES
                (%s, %s, %s, %s, %s,
                 %s, %s, %s, %s,
                 %s, %s,
                 %s, %s, %s,
                 %s, %s, %s, %s)
            ON CONFLICT (dedup_hash) DO UPDATE
                SET title        = EXCLUDED.title,
                    supply_type  = EXCLUDED.supply_type,
                    gu_name      = EXCLUDED.gu_name,
                    bjd_code     = EXCLUDED.bjd_code,
                    apply_start  = EXCLUDED.apply_start,
                    apply_end    = EXCLUDED.apply_end,
                    winner_announce_date = EXCLUDED.winner_announce_date,
                    contract_date = EXCLUDED.contract_date,
                    source_url   = EXCLUDED.source_url,
                    summary_json = EXCLUDED.summary_json,
                    price_cap_yn = EXCLUDED.price_cap_yn,
                    dong_name    = EXCLUDED.dong_name,
                    complex_norm = EXCLUDED.complex_norm,
                    property_type = EXCLUDED.property_type,
                    updated_at   = now()
            RETURNING id, (xmax = 0) AS is_insert
            """,
            (
                source_code, source_ref_id, pblanc_no, title, supply_type,
                gu_name, bjd_code, apply_start_d, apply_end_d,
                winner_d, contract_d,
                source_url, Jsonb(summary_json), price_cap_yn,
                dong_name, complex_norm, dedup_hash, property_type,
            ),
        ).fetchone()

        ann_id    = row["id"]
        is_insert = row["is_insert"]

        today = datetime.now(KST).date()
        cutoff = event_cutoff or today

        if emit_events and is_insert and today >= cutoff and (apply_end_d is None or apply_end_d >= today):
            # 신규 공고. 단, 첫 수집 백필로 들어온 이미-마감 공고(apply_end 과거)는
            # "새 공고"로 알리지 않는다 — 끝난 공고 알림은 무의미하고 알림함을 오염시킨다.
            emitter(conn, "ANNOUNCEMENT_NEW", "ANNOUNCEMENT", ann_id,
                    gu_name, bjd_code, _SCORE["ANNOUNCEMENT_NEW"], f"ANN_NEW:{dedup_hash}")

        upsert_scheduled_event(
            conn, event_type="APPLICATION_START", ref_type="ANNOUNCEMENT", ref_id=ann_id,
            gu_name=gu_name, bjd_code=bjd_code, base_score=_SCORE["APPLICATION_START"],
            milestone="ON_DATE", schedule_date=apply_start_d, cutoff=cutoff,
            enabled=emit_events,
        )

        for milestone, (days_before, score) in _DEADLINE_MILESTONES.items():
            schedule_date = apply_end_d - timedelta(days=days_before) if apply_end_d else None
            upsert_scheduled_event(
                conn, event_type="APPLICATION_DEADLINE", ref_type="ANNOUNCEMENT",
                ref_id=ann_id, gu_name=gu_name, bjd_code=bjd_code, base_score=score,
                milestone=milestone, schedule_date=schedule_date, cutoff=cutoff,
                enabled=emit_events,
            )

        upsert_scheduled_event(
            conn, event_type="WINNER_ANNOUNCEMENT", ref_type="ANNOUNCEMENT", ref_id=ann_id,
            gu_name=gu_name, bjd_code=bjd_code, base_score=_SCORE["WINNER_ANNOUNCEMENT"],
            milestone="ON_DATE", schedule_date=winner_d, cutoff=cutoff,
            enabled=emit_events,
        )
        upsert_scheduled_event(
            conn, event_type="CONTRACT", ref_type="ANNOUNCEMENT", ref_id=ann_id,
            gu_name=gu_name, bjd_code=bjd_code, base_score=_SCORE["CONTRACT"],
            milestone="ON_DATE", schedule_date=contract_d, cutoff=cutoff,
            enabled=emit_events,
        )

        # 통합 캘린더 동기화 (날짜 필드 → calendar_items, 멱등)
        sync_announcement_calendar(
            conn, ann_id, gu_name, apply_start_d, apply_end_d, winner_d, contract_d
        )

        return is_insert


def repair_inverted_application_dates(source_code: str) -> int:
    """기존 역전 공고의 시작일과 파생 캘린더·예약 이벤트를 Collector 경계에서 보정한다."""
    today = datetime.now(KST).date()
    with get_conn() as conn:
        rows = conn.execute(
            """
            SELECT id, gu_name, bjd_code, apply_end, winner_announce_date, contract_date
            FROM housing_announcements
            WHERE source_code=%s
              AND apply_start IS NOT NULL
              AND apply_end IS NOT NULL
              AND apply_start > apply_end
            FOR UPDATE
            """,
            (source_code,),
        ).fetchall()
        for row in rows:
            conn.execute(
                "UPDATE housing_announcements SET apply_start=NULL, updated_at=now() WHERE id=%s",
                (row["id"],),
            )
            upsert_scheduled_event(
                conn,
                event_type="APPLICATION_START",
                ref_type="ANNOUNCEMENT",
                ref_id=row["id"],
                gu_name=row["gu_name"],
                bjd_code=row["bjd_code"],
                base_score=_SCORE["APPLICATION_START"],
                milestone="ON_DATE",
                schedule_date=None,
                cutoff=today,
            )
            sync_announcement_calendar(
                conn,
                row["id"],
                row["gu_name"],
                None,
                row["apply_end"],
                row["winner_announce_date"],
                row["contract_date"],
            )
        return len(rows)


def backfill_announcement_region() -> tuple[int, int]:
    """저장된 청약홈 raw_payload에서 기존 공고의 법정동·bjd_code를 재해석한다.

    외부 API를 호출하지 않고 이미 보존한 원문의 HSSPLY_ADRES만 다시 읽는다.
    자치구까지만 해석되는 주소는 bjd_code를 채우지 않고 남겨 자치구 폴백에 맡긴다.
    """
    from ..adapters.applyhome import _gu_from_addr, _legal_dong_from_addr
    from ..common.regions import active_gu_names

    gu_names = active_gu_names()
    with get_conn() as conn:
        rows = conn.execute(
            """
            SELECT DISTINCT ON (d->>'PBLANC_NO')
                   d->>'PBLANC_NO' AS pblanc_no,
                   d->>'HSSPLY_ADRES' AS adres
            FROM raw_payload, jsonb_array_elements(payload->'data') d
            WHERE source_code LIKE 'APPLYHOME%'
              AND d->>'PBLANC_NO' IS NOT NULL
              AND d->>'HSSPLY_ADRES' IS NOT NULL
            ORDER BY d->>'PBLANC_NO', id DESC
            """
        ).fetchall()

        updated = 0
        for row in rows:
            gu_name = _gu_from_addr(row["adres"], gu_names)
            dong_name, bjd_code = _legal_dong_from_addr(row["adres"], gu_name)
            if bjd_code is None and dong_name is None:
                continue
            updated += conn.execute(
                """
                UPDATE housing_announcements
                   SET bjd_code=%s, dong_name=%s, updated_at=now()
                 WHERE pblanc_no=%s
                   AND (bjd_code IS DISTINCT FROM %s OR dong_name IS DISTINCT FROM %s)
                """,
                (bjd_code, dong_name, row["pblanc_no"], bjd_code, dong_name),
            ).rowcount
    return len(rows), updated
