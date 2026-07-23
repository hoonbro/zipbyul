"""Collector-owned Phase 1 margin review command worker."""

from __future__ import annotations

import logging
from uuid import UUID, uuid4

from .adapters.base import psycopg_json
from .common.db import get_conn

logger = logging.getLogger(__name__)

_SUPPORTED = ("PROJECT_COMPLEX_CROSSWALK_REVIEW",)


def _claim_one(worker_id: str) -> tuple[int, UUID] | None:
    with get_conn() as conn:
        row = conn.execute(
            """
            SELECT id
            FROM margin_review_command
            WHERE status='PENDING'
              AND next_attempt_at <= now()
              AND command_type = ANY(%s)
            ORDER BY id
            FOR UPDATE SKIP LOCKED
            LIMIT 1
            """,
            (list(_SUPPORTED),),
        ).fetchone()
        if row is None:
            return None
        token = uuid4()
        conn.execute(
            """
            UPDATE margin_review_command
            SET status='RUNNING', claim_token=%s, claimed_by=%s,
                claimed_at=now(), lease_expires_at=now() + interval '5 minutes',
                attempt_count=attempt_count+1
            WHERE id=%s AND status='PENDING'
            """,
            (token, worker_id, row["id"]),
        )
        return row["id"], token


def _fail(command_id: int, claim_token: UUID, failure_code: str) -> None:
    with get_conn() as conn:
        conn.execute(
            """
            UPDATE margin_review_command
            SET status='FAILED', failure_code=%s, completed_at=now(),
                result_json=%s
            WHERE id=%s AND status='RUNNING' AND claim_token=%s
            """,
            (
                failure_code[:100],
                psycopg_json({"failureCode": failure_code[:100]}),
                command_id,
                claim_token,
            ),
        )


def _apply_crosswalk(command_id: int, claim_token: UUID) -> None:
    with get_conn() as conn:
        command = conn.execute(
            """
            SELECT *
            FROM margin_review_command
            WHERE id=%s AND status='RUNNING' AND claim_token=%s
            FOR UPDATE
            """,
            (command_id, claim_token),
        ).fetchone()
        if command is None:
            return
        payload = command["payload"] or {}
        decision = str(payload.get("decision") or "").upper()
        if decision not in {"VERIFIED", "REJECTED"}:
            raise ValueError("INVALID_REVIEW_DECISION")

        current = conn.execute(
            """
            SELECT revision.*
            FROM housing_project_complex_crosswalk_revision revision
            WHERE revision.project_id=%s
              AND revision.complex_id=%s
              AND NOT EXISTS (
                SELECT 1 FROM housing_project_complex_crosswalk_revision next_revision
                WHERE next_revision.supersedes_revision_id=revision.id
              )
            ORDER BY revision.known_at DESC, revision.id DESC
            LIMIT 1
            FOR UPDATE
            """,
            (command["target_project_id"], command["target_complex_id"]),
        ).fetchone()
        if current is None:
            raise ValueError("CROSSWALK_CANDIDATE_MISSING")
        if command["expected_revision_id"] is None:
            raise ValueError("EXPECTED_REVISION_REQUIRED")
        if current["id"] != command["expected_revision_id"]:
            raise ValueError("STALE_EXPECTED_REVISION")
        if current["crosswalk_status"] != "UNVERIFIED":
            raise ValueError("CROSSWALK_ALREADY_REVIEWED")

        actor = f"{command['requested_by_issuer']}:{command['requested_by']}"
        revision_id = conn.execute(
            """
            INSERT INTO housing_project_complex_crosswalk_revision
                (project_id, complex_id, crosswalk_status, identity_source,
                 known_at, supersedes_revision_id, reviewed_by, reviewed_at)
            VALUES (%s, %s, %s, %s, now(), %s, %s, now())
            RETURNING id
            """,
            (
                command["target_project_id"],
                command["target_complex_id"],
                decision,
                f"REVIEW_COMMAND:{command_id}",
                current["id"],
                actor,
            ),
        ).fetchone()["id"]
        conn.execute(
            """
            INSERT INTO margin_review_command_result
                (command_id, project_complex_crosswalk_revision_id)
            VALUES (%s, %s)
            """,
            (command_id, revision_id),
        )
        conn.execute(
            """
            UPDATE margin_review_command
            SET status='DONE', completed_at=now(),
                result_json=%s
            WHERE id=%s AND status='RUNNING' AND claim_token=%s
            """,
            (
                psycopg_json(
                    {
                        "decision": decision,
                        "crosswalkRevisionId": revision_id,
                    }
                ),
                command_id,
                claim_token,
            ),
        )


def drain_one_margin_review_command(worker_id: str = "collector-margin-review") -> bool:
    claimed = _claim_one(worker_id)
    if claimed is None:
        return False
    command_id, claim_token = claimed
    try:
        _apply_crosswalk(command_id, claim_token)
    except Exception as exc:
        failure_code = str(exc) if isinstance(exc, ValueError) else type(exc).__name__.upper()
        logger.warning(
            "[MARGIN_REVIEW] command=%s 실패 code=%s",
            command_id,
            failure_code,
        )
        _fail(command_id, claim_token, failure_code)
    return True
