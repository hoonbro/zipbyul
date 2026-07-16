"""PR7 예약 알림 milestone·상태 전이·백필 억제 회귀 테스트."""

from datetime import date, timedelta
from uuid import uuid4
from zoneinfo import ZoneInfo

import pytest

from jipbyul_collector.normalize import announcement

KST = ZoneInfo("Asia/Seoul")


def _scheduled(conn, *, ref_id: int, milestone: str, day: date) -> None:
    announcement.upsert_scheduled_event(
        conn,
        event_type="APPLICATION_DEADLINE",
        ref_type="ANNOUNCEMENT",
        ref_id=ref_id,
        gu_name="마포구",
        bjd_code=None,
        base_score={"D3": 2, "D1": 3, "D0": 4}[milestone],
        milestone=milestone,
        schedule_date=day,
        cutoff=date.today(),
    )


def test_deadline_creates_stable_d3_d1_d0_keys_at_nine_kst(
    monkeypatch, postgres_get_conn
):
    monkeypatch.setattr(announcement, "get_conn", postgres_get_conn)
    ref = "PR7-MILESTONE"
    today = date.today()
    end = today + timedelta(days=10)
    with postgres_get_conn() as conn:
        conn.execute("DELETE FROM domain_event WHERE ref_type='ANNOUNCEMENT'")
        conn.execute(
            "DELETE FROM housing_announcements WHERE source_ref_id=%s",
            (ref,),
        )

    announcement.upsert_announcement(
        source_code="APPLYHOME_APT",
        source_ref_id=ref,
        pblanc_no=ref,
        title="마포구 테스트 공고",
        supply_type="PRIVATE_SALE",
        gu_name="마포구",
        bjd_code=None,
        apply_start=None,
        apply_end=end.isoformat(),
        winner_date=None,
        contract_date=None,
        source_url=None,
        summary_json={},
        emitter=lambda *args, **kwargs: None,
        event_cutoff=today,
    )

    with postgres_get_conn() as conn:
        rows = conn.execute(
            """
            SELECT id, milestone, scheduled_at, dedup_hash, base_score
            FROM domain_event
            WHERE event_type='APPLICATION_DEADLINE'
            ORDER BY milestone
            """
        ).fetchall()
    assert {row["milestone"] for row in rows} == {"D3", "D1", "D0"}
    assert len({row["dedup_hash"] for row in rows}) == 3
    expected = {"D3": end - timedelta(days=3), "D1": end - timedelta(days=1), "D0": end}
    assert {
        row["milestone"]: row["scheduled_at"].astimezone(KST).date() for row in rows
    } == expected
    assert all(row["scheduled_at"].astimezone(KST).hour == 9 for row in rows)
    assert {row["milestone"]: row["base_score"] for row in rows} == {
        "D3": 2,
        "D1": 3,
        "D0": 4,
    }


@pytest.mark.parametrize(
    ("initial_status", "expected_status", "schedule_moves"),
    [
        ("NEW", "NEW", True),
        ("CLAIMED", "NEW", True),
        ("FAILED", "FAILED", True),
        ("DONE", "DONE", False),
        ("CANCELLED", "NEW", True),
    ],
)
def test_schedule_change_obeys_event_state(
    postgres_get_conn, initial_status, expected_status, schedule_moves
):
    ref_id = abs(hash((initial_status, uuid4()))) % 2_000_000_000
    first_day = date.today() + timedelta(days=10)
    moved_day = first_day + timedelta(days=2)
    with postgres_get_conn() as conn:
        _scheduled(conn, ref_id=ref_id, milestone="D3", day=first_day)
        claim_token = uuid4() if initial_status == "CLAIMED" else None
        conn.execute(
            """
            UPDATE domain_event
            SET status=%s, claim_token=%s, claimed_at=CASE WHEN %s='CLAIMED' THEN now() END,
                cancelled_at=CASE WHEN %s='CANCELLED' THEN now() END,
                terminal_at=CASE WHEN %s IN ('FAILED','DONE','CANCELLED') THEN now() END
            WHERE ref_type='ANNOUNCEMENT' AND ref_id=%s AND milestone='D3'
            """,
            (
                initial_status,
                claim_token,
                initial_status,
                initial_status,
                initial_status,
                ref_id,
            ),
        )
        _scheduled(conn, ref_id=ref_id, milestone="D3", day=moved_day)
        row = conn.execute(
            """
            SELECT status, scheduled_at, claim_token, schedule_revision_count
            FROM domain_event
            WHERE ref_type='ANNOUNCEMENT' AND ref_id=%s AND milestone='D3'
            """,
            (ref_id,),
        ).fetchone()

    assert row["status"] == expected_status
    expected_day = moved_day if schedule_moves else first_day
    assert row["scheduled_at"].astimezone(KST).date() == expected_day
    assert row["claim_token"] is None
    assert row["schedule_revision_count"] == 1


def test_schedule_removal_cancels_new_event_and_backfill_emits_nothing(
    monkeypatch, postgres_get_conn
):
    ref_id = abs(hash(uuid4())) % 2_000_000_000
    future = date.today() + timedelta(days=10)
    with postgres_get_conn() as conn:
        _scheduled(conn, ref_id=ref_id, milestone="D0", day=future)
        announcement.upsert_scheduled_event(
            conn,
            event_type="APPLICATION_DEADLINE",
            ref_type="ANNOUNCEMENT",
            ref_id=ref_id,
            gu_name="마포구",
            bjd_code=None,
            base_score=4,
            milestone="D0",
            schedule_date=None,
            cutoff=date.today(),
        )
        row = conn.execute(
            """
            SELECT status, cancel_reason FROM domain_event
            WHERE ref_type='ANNOUNCEMENT' AND ref_id=%s AND milestone='D0'
            """,
            (ref_id,),
        ).fetchone()
    assert row == {"status": "CANCELLED", "cancel_reason": "SCHEDULE_REMOVED"}

    done_ref_id = ref_id + 1
    with postgres_get_conn() as conn:
        _scheduled(conn, ref_id=done_ref_id, milestone="D0", day=future)
        conn.execute(
            """
            UPDATE domain_event SET status='DONE', terminal_at=now()
            WHERE ref_type='ANNOUNCEMENT' AND ref_id=%s AND milestone='D0'
            """,
            (done_ref_id,),
        )
        announcement.upsert_scheduled_event(
            conn,
            event_type="APPLICATION_DEADLINE",
            ref_type="ANNOUNCEMENT",
            ref_id=done_ref_id,
            gu_name="마포구",
            bjd_code=None,
            base_score=4,
            milestone="D0",
            schedule_date=None,
            cutoff=date.today(),
        )
        done = conn.execute(
            """
            SELECT status, cancel_reason, cancelled_at FROM domain_event
            WHERE ref_type='ANNOUNCEMENT' AND ref_id=%s AND milestone='D0'
            """,
            (done_ref_id,),
        ).fetchone()
    assert done["status"] == "DONE"
    assert done["cancel_reason"] == "SCHEDULE_REMOVED"
    assert done["cancelled_at"] is not None

    monkeypatch.setattr(announcement, "get_conn", postgres_get_conn)
    source_ref = f"PR7-BACKFILL-{uuid4()}"
    announcement.upsert_announcement(
        source_code="APPLYHOME_APT",
        source_ref_id=source_ref,
        pblanc_no=source_ref,
        title="백필 공고",
        supply_type="PRIVATE_SALE",
        gu_name="마포구",
        bjd_code=None,
        apply_start=future.isoformat(),
        apply_end=(future + timedelta(days=3)).isoformat(),
        winner_date=None,
        contract_date=None,
        source_url=None,
        summary_json={},
        emitter=lambda *args, **kwargs: pytest.fail("백필에서 즉시 event가 발행됨"),
        emit_events=False,
        event_cutoff=date.today(),
    )
    with postgres_get_conn() as conn:
        ann_id = conn.execute(
            "SELECT id FROM housing_announcements WHERE source_ref_id=%s",
            (source_ref,),
        ).fetchone()["id"]
        count = conn.execute(
            "SELECT count(*) AS count FROM domain_event WHERE ref_id=%s",
            (ann_id,),
        ).fetchone()["count"]
    assert count == 0


def test_repair_inverted_dates_removes_start_calendar_and_cancels_event(
    monkeypatch, postgres_get_conn
):
    monkeypatch.setattr(announcement, "get_conn", postgres_get_conn)
    start = date.today() + timedelta(days=10)
    end = date.today() + timedelta(days=5)
    source_ref = f"PR7-INVERTED-{uuid4()}"
    with postgres_get_conn() as conn:
        ann_id = conn.execute(
            """
            INSERT INTO housing_announcements
                (source_code, source_ref_id, title, supply_type, gu_name,
                 apply_start, apply_end, summary_json, dedup_hash)
            VALUES ('LH_NOTICE', %s, '역전 공고', 'HAPPY_HOUSE', '마포구',
                    %s, %s, '{}', %s)
            RETURNING id
            """,
            (source_ref, start, end, announcement._make_hash("LH_NOTICE", source_ref)),
        ).fetchone()["id"]
        announcement.sync_announcement_calendar(
            conn, ann_id, "마포구", start, end, None, None
        )
        announcement.upsert_scheduled_event(
            conn,
            event_type="APPLICATION_START",
            ref_type="ANNOUNCEMENT",
            ref_id=ann_id,
            gu_name="마포구",
            bjd_code=None,
            base_score=2,
            milestone="ON_DATE",
            schedule_date=start,
            cutoff=date.today(),
        )

    assert announcement.repair_inverted_application_dates("LH_NOTICE") == 1

    with postgres_get_conn() as conn:
        repaired = conn.execute(
            "SELECT apply_start, apply_end FROM housing_announcements WHERE id=%s",
            (ann_id,),
        ).fetchone()
        calendar_types = conn.execute(
            "SELECT event_type FROM calendar_items WHERE ref_type='ANNOUNCEMENT' AND ref_id=%s",
            (ann_id,),
        ).fetchall()
        event = conn.execute(
            """
            SELECT status, cancel_reason FROM domain_event
            WHERE ref_type='ANNOUNCEMENT' AND ref_id=%s
              AND event_type='APPLICATION_START' AND milestone='ON_DATE'
            """,
            (ann_id,),
        ).fetchone()

    assert repaired == {"apply_start": None, "apply_end": end}
    assert calendar_types == [{"event_type": "APPLICATION_DEADLINE"}]
    assert event == {"status": "CANCELLED", "cancel_reason": "SCHEDULE_REMOVED"}
