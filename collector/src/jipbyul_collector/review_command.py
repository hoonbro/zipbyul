"""Collector-owned Phase 1 margin review command worker."""

from __future__ import annotations

import logging
from uuid import UUID, uuid4

from .adapters.base import psycopg_json
from .common.db import get_conn
from .common.settings import MARGIN_REVIEW_DRAIN_BATCH
from .normalize.transaction import (
    link_verified_complex_transactions,
    unlink_complex_transactions,
)

logger = logging.getLogger(__name__)

_SUPPORTED = (
    "PROJECT_COMPLEX_CROSSWALK_REVIEW",
    "ANNOUNCEMENT_CLASSIFICATION_REVIEW",
    "COMPLEX_IDENTITY_REVIEW",
)


def _claim_one(worker_id: str) -> tuple[int, UUID, str] | None:
    with get_conn() as conn:
        row = conn.execute(
            """
            SELECT id, command_type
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
        return row["id"], token, row["command_type"]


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


def _apply_complex_identity(command_id: int, claim_token: UUID) -> None:
    """사람의 단지 신원 결정을 적용하고 그 단지의 실거래 연결을 맞춘다.

    최초 승격뿐 아니라 §17-1.7의 정정·재검증도 같은 경로로 처리한다. 이미 결정된
    단지도 expected_revision_id가 현재 head와 일치하면 새 결정을 append할 수 있고,
    VERIFIED가 풀리면 그 단지에 붙었던 실거래 연결을 함께 해제한다.
    """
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
        # UNVERIFIED는 승인을 철회해 재검토 대기로 되돌리는 정정 결정이다.
        if decision not in {"VERIFIED", "REJECTED", "UNVERIFIED"}:
            raise ValueError("INVALID_REVIEW_DECISION")

        current = conn.execute(
            """
            SELECT revision.*
            FROM housing_complex_revision revision
            WHERE revision.complex_id=%s
              AND NOT EXISTS (
                SELECT 1 FROM housing_complex_revision next_revision
                WHERE next_revision.supersedes_revision_id=revision.id
              )
            ORDER BY revision.known_at DESC, revision.id DESC
            LIMIT 1
            FOR UPDATE
            """,
            (command["target_complex_id"],),
        ).fetchone()
        if current is None:
            raise ValueError("COMPLEX_REVISION_MISSING")
        if command["expected_revision_id"] is None:
            raise ValueError("EXPECTED_REVISION_REQUIRED")
        if current["id"] != command["expected_revision_id"]:
            raise ValueError("STALE_EXPECTED_REVISION")
        if current["identity_status"] == decision:
            raise ValueError("COMPLEX_DECISION_UNCHANGED")

        # 승격은 현재 head의 속성을 그대로 승계한다. 원천이 속성을 바꾸면
        # adapter가 UNVERIFIED revision을 새로 append하므로 재검토가 필요해진다.
        revision_id = conn.execute(
            """
            INSERT INTO housing_complex_revision
                (complex_id, bjd_code, exact_address, display_name,
                 latitude, longitude, approval_date, household_count,
                 identity_status, identity_source, known_at,
                 supersedes_revision_id, source_payload_id, source_payload_hash,
                 source_artifact_id)
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, now(), %s, %s, %s, %s)
            RETURNING id
            """,
            (
                current["complex_id"],
                current["bjd_code"],
                current["exact_address"],
                current["display_name"],
                current["latitude"],
                current["longitude"],
                current["approval_date"],
                current["household_count"],
                decision,
                f"REVIEW_COMMAND:{command_id}",
                current["id"],
                current["source_payload_id"],
                current["source_payload_hash"],
                current["source_artifact_id"],
            ),
        ).fetchone()["id"]
        conn.execute(
            """
            INSERT INTO margin_review_command_result
                (command_id, complex_revision_id)
            VALUES (%s, %s)
            """,
            (command_id, revision_id),
        )

        linked = 0
        unlinked = 0
        if decision == "VERIFIED":
            linked = link_verified_complex_transactions(conn, current["complex_id"])
        else:
            # 승격이 풀리면 이 단지에 붙어 있던 연결을 남겨두지 않는다.
            unlinked = unlink_complex_transactions(conn, current["complex_id"])

        conn.execute(
            """
            UPDATE margin_review_command
            SET status='DONE', completed_at=now(), result_json=%s
            WHERE id=%s AND status='RUNNING' AND claim_token=%s
            """,
            (
                psycopg_json(
                    {
                        "decision": decision,
                        "previousDecision": current["identity_status"],
                        "complexRevisionId": revision_id,
                        "linkedTransactionCount": linked,
                        "unlinkedTransactionCount": unlinked,
                    }
                ),
                command_id,
                claim_token,
            ),
        )


def _apply_classification(command_id: int, claim_token: UUID) -> None:
    property_interests = {
        "COMPLETED_OWNERSHIP",
        "PRESALE_RIGHT",
        "OCCUPANCY_RIGHT",
        "UNKNOWN",
    }
    resupply_reasons = {
        "INITIAL_SUPPLY",
        "REMAINDER",
        "CONTRACT_CANCELLATION",
        "ILLEGAL_ACT_REISSUE",
        "OPTIONAL_SUPPLY",
        "UNKNOWN",
    }
    occupancy_states = {"PRE_OCCUPANCY", "POST_OCCUPANCY", "UNKNOWN"}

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
        property_interest = str(payload.get("propertyInterest") or "").upper()
        resupply_reason = str(payload.get("resupplyReason") or "").upper()
        occupancy_state = str(payload.get("occupancyState") or "").upper()
        if property_interest not in property_interests:
            raise ValueError("INVALID_PROPERTY_INTEREST")
        if resupply_reason not in resupply_reasons:
            raise ValueError("INVALID_RESUPPLY_REASON")
        if occupancy_state not in occupancy_states:
            raise ValueError("INVALID_OCCUPANCY_STATE")

        announcement = conn.execute(
            """
            SELECT id, project_id
            FROM housing_announcements
            WHERE id=%s
            FOR UPDATE
            """,
            (command["target_announcement_id"],),
        ).fetchone()
        if announcement is None:
            raise ValueError("ANNOUNCEMENT_MISSING")
        if announcement["project_id"] is None:
            raise ValueError("ANNOUNCEMENT_PROJECT_MISSING")

        current = conn.execute(
            """
            SELECT revision.*
            FROM housing_announcement_classification_revision revision
            WHERE revision.announcement_id=%s
              AND NOT EXISTS (
                SELECT 1
                FROM housing_announcement_classification_revision next_revision
                WHERE next_revision.supersedes_revision_id=revision.id
              )
            ORDER BY revision.known_at DESC, revision.id DESC
            LIMIT 1
            FOR UPDATE
            """,
            (announcement["id"],),
        ).fetchone()
        expected_revision_id = command["expected_revision_id"]
        if current is None and expected_revision_id is not None:
            raise ValueError("STALE_EXPECTED_REVISION")
        if current is not None and expected_revision_id is None:
            raise ValueError("EXPECTED_REVISION_REQUIRED")
        if current is not None and current["id"] != expected_revision_id:
            raise ValueError("STALE_EXPECTED_REVISION")

        revision_id = conn.execute(
            """
            INSERT INTO housing_announcement_classification_revision
                (announcement_id, project_id, property_interest, resupply_reason,
                 occupancy_state, known_at, supersedes_revision_id)
            VALUES (%s, %s, %s, %s, %s, now(), %s)
            RETURNING id
            """,
            (
                announcement["id"],
                announcement["project_id"],
                property_interest,
                resupply_reason,
                occupancy_state,
                current["id"] if current else None,
            ),
        ).fetchone()["id"]
        conn.execute(
            """
            UPDATE housing_announcements
            SET property_interest=%s,
                resupply_reason=%s,
                occupancy_state=%s,
                updated_at=now()
            WHERE id=%s
            """,
            (
                property_interest,
                resupply_reason,
                occupancy_state,
                announcement["id"],
            ),
        )
        conn.execute(
            """
            INSERT INTO margin_review_command_result
                (command_id, announcement_classification_revision_id)
            VALUES (%s, %s)
            """,
            (command_id, revision_id),
        )
        conn.execute(
            """
            UPDATE margin_review_command
            SET status='DONE', completed_at=now(), result_json=%s
            WHERE id=%s AND status='RUNNING' AND claim_token=%s
            """,
            (
                psycopg_json(
                    {
                        "announcementId": announcement["id"],
                        "classificationRevisionId": revision_id,
                        "propertyInterest": property_interest,
                        "resupplyReason": resupply_reason,
                        "occupancyState": occupancy_state,
                    }
                ),
                command_id,
                claim_token,
            ),
        )


def drain_margin_review_commands(
    worker_id: str = "collector-margin-review", *, limit: int | None = None
) -> int:
    """대기 중인 review command를 큐가 빌 때까지(상한 안에서) 적용하고 처리 건수를 돌려준다.

    한 건 적용은 수십 ms라 tick당 한 건만 처리하면 운영자가 100건을 승인했을 때
    소비에만 수십 분이 걸린다. 상한은 한 tick이 스케줄러를 오래 붙잡지 않게 한다.
    """
    budget = MARGIN_REVIEW_DRAIN_BATCH if limit is None else max(limit, 1)
    applied = 0
    while applied < budget and drain_one_margin_review_command(worker_id):
        applied += 1
    return applied


def drain_one_margin_review_command(worker_id: str = "collector-margin-review") -> bool:
    claimed = _claim_one(worker_id)
    if claimed is None:
        return False
    command_id, claim_token, command_type = claimed
    try:
        if command_type == "PROJECT_COMPLEX_CROSSWALK_REVIEW":
            _apply_crosswalk(command_id, claim_token)
        elif command_type == "ANNOUNCEMENT_CLASSIFICATION_REVIEW":
            _apply_classification(command_id, claim_token)
        elif command_type == "COMPLEX_IDENTITY_REVIEW":
            _apply_complex_identity(command_id, claim_token)
        else:
            raise ValueError("UNSUPPORTED_REVIEW_COMMAND")
    except Exception as exc:
        failure_code = str(exc) if isinstance(exc, ValueError) else type(exc).__name__.upper()
        logger.warning(
            "[MARGIN_REVIEW] command=%s 실패 code=%s",
            command_id,
            failure_code,
        )
        _fail(command_id, claim_token, failure_code)
    return True
