"""공고 분류 review command의 Collector 적용 회귀 테스트."""

from uuid import uuid4

import jipbyul_collector.review_command as review_command
from jipbyul_collector.adapters.base import psycopg_json


def _seed_announcement(conn) -> int:
    suffix = uuid4().hex
    project_id = conn.execute(
        """
        INSERT INTO housing_project
            (project_key, property_type, identity_status, identity_source)
        VALUES (%s, 'APARTMENT', 'VERIFIED', 'TEST')
        RETURNING id
        """,
        (f"classification-project-{suffix}",),
    ).fetchone()["id"]
    return conn.execute(
        """
        INSERT INTO housing_announcements
            (source_code, source_ref_id, title, gu_name, summary_json,
             dedup_hash, property_type, project_id)
        VALUES ('APPLYHOME_UNRANKED', %s, '분류 command 테스트', '강남구',
                '{}'::jsonb, %s, 'APARTMENT', %s)
        RETURNING id
        """,
        (f"classification-{suffix}", f"classification-{suffix}", project_id),
    ).fetchone()["id"]


def _issue(conn, announcement_id: int, expected_revision_id: int | None, *, key: str) -> int:
    return conn.execute(
        """
        INSERT INTO margin_review_command
            (command_type, target_type, target_announcement_id,
             expected_revision_id, payload, idempotency_key,
             requested_by, requested_by_issuer, request_reason)
        VALUES ('ANNOUNCEMENT_CLASSIFICATION_REVIEW',
                'ANNOUNCEMENT_CLASSIFICATION', %s, %s, %s, %s,
                'tester', 'admin-console', '공고 원문과 사용승인일 확인')
        RETURNING id
        """,
        (
            announcement_id,
            expected_revision_id,
            psycopg_json(
                {
                    "propertyInterest": "COMPLETED_OWNERSHIP",
                    "resupplyReason": "REMAINDER",
                    "occupancyState": "POST_OCCUPANCY",
                }
            ),
            key,
        ),
    ).fetchone()["id"]


def test_classification_command_appends_revision_and_result(
    monkeypatch, postgres_get_conn
):
    monkeypatch.setattr(review_command, "get_conn", postgres_get_conn)
    with postgres_get_conn() as conn:
        announcement_id = _seed_announcement(conn)
        command_id = _issue(
            conn, announcement_id, None, key=f"classification-{uuid4().hex}"
        )

    assert review_command.drain_one_margin_review_command("classification-test-worker")

    with postgres_get_conn() as conn:
        command = conn.execute(
            "SELECT status, result_json FROM margin_review_command WHERE id=%s",
            (command_id,),
        ).fetchone()
        revision = conn.execute(
            """
            SELECT id, property_interest, resupply_reason, occupancy_state,
                   supersedes_revision_id
            FROM housing_announcement_classification_revision
            WHERE announcement_id=%s
            """,
            (announcement_id,),
        ).fetchone()
        result = conn.execute(
            """
            SELECT announcement_classification_revision_id
            FROM margin_review_command_result
            WHERE command_id=%s
            """,
            (command_id,),
        ).fetchone()
        read_model = conn.execute(
            """
            SELECT property_interest, resupply_reason, occupancy_state
            FROM housing_announcements
            WHERE id=%s
            """,
            (announcement_id,),
        ).fetchone()

    assert command["status"] == "DONE"
    assert command["result_json"]["classificationRevisionId"] == revision["id"]
    assert revision["property_interest"] == "COMPLETED_OWNERSHIP"
    assert revision["resupply_reason"] == "REMAINDER"
    assert revision["occupancy_state"] == "POST_OCCUPANCY"
    assert revision["supersedes_revision_id"] is None
    assert result["announcement_classification_revision_id"] == revision["id"]
    assert read_model["property_interest"] == "COMPLETED_OWNERSHIP"
    assert read_model["resupply_reason"] == "REMAINDER"
    assert read_model["occupancy_state"] == "POST_OCCUPANCY"


def test_classification_command_rejects_stale_expected_revision(
    monkeypatch, postgres_get_conn
):
    monkeypatch.setattr(review_command, "get_conn", postgres_get_conn)
    with postgres_get_conn() as conn:
        announcement_id = _seed_announcement(conn)
        command_id = _issue(
            conn, announcement_id, 999_999_999, key=f"classification-{uuid4().hex}"
        )

    assert review_command.drain_one_margin_review_command("classification-test-worker")

    with postgres_get_conn() as conn:
        command = conn.execute(
            "SELECT status, failure_code FROM margin_review_command WHERE id=%s",
            (command_id,),
        ).fetchone()
        revision_count = conn.execute(
            """
            SELECT count(*) AS count
            FROM housing_announcement_classification_revision
            WHERE announcement_id=%s
            """,
            (announcement_id,),
        ).fetchone()["count"]

    assert command["status"] == "FAILED"
    assert command["failure_code"] == "STALE_EXPECTED_REVISION"
    assert revision_count == 0
