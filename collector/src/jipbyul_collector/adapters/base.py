"""공통 어댑터 인터페이스 + 잡 로그 래퍼."""
import hashlib
import logging
from abc import ABC, abstractmethod
from dataclasses import asdict, dataclass, field
from datetime import datetime, timezone

import httpx

from ..common.db import get_conn
from ..contract_enums import COLLECTION_STATUSES, EVENT_TYPES, require_contract_value

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class FailureReason:
    adapter: str
    endpoint: str | None
    region: str | None
    period: str | None
    error_code: str


@dataclass
class CollectResult:
    attempted_count: int
    fetched_count: int
    succeeded_count: int
    failed_count: int
    new_count: int
    duplicate_count: int
    excluded_count: int = 0
    failure_reasons: list[FailureReason] = field(default_factory=list)
    details: dict = field(default_factory=dict)
    status: str = "FAILED"

    def __post_init__(self) -> None:
        require_contract_value("collection_status", self.status, COLLECTION_STATUSES)

    @classmethod
    def build(
        cls,
        *,
        attempted_count: int,
        fetched_count: int,
        succeeded_count: int,
        failed_count: int,
        new_count: int,
        duplicate_count: int | None = None,
        excluded_count: int = 0,
        failure_reasons: list[FailureReason] | None = None,
        details: dict | None = None,
    ) -> "CollectResult":
        reasons = failure_reasons or []
        if failed_count == 0 and succeeded_count == attempted_count and not reasons:
            status = "SUCCESS"
        elif succeeded_count > 0 and failed_count > 0:
            status = "PARTIAL"
        else:
            status = "FAILED"
        return cls(
            attempted_count=attempted_count,
            fetched_count=fetched_count,
            succeeded_count=succeeded_count,
            failed_count=failed_count,
            new_count=new_count,
            duplicate_count=(
                max(fetched_count - new_count - excluded_count, 0)
                if duplicate_count is None else duplicate_count
            ),
            excluded_count=excluded_count,
            failure_reasons=reasons,
            details=details or {},
            status=status,
        )

    @classmethod
    def combine(cls, results: list["CollectResult"]) -> "CollectResult":
        return cls.build(
            attempted_count=sum(result.attempted_count for result in results),
            fetched_count=sum(result.fetched_count for result in results),
            succeeded_count=sum(result.succeeded_count for result in results),
            failed_count=sum(result.failed_count for result in results),
            new_count=sum(result.new_count for result in results),
            duplicate_count=sum(result.duplicate_count for result in results),
            excluded_count=sum(result.excluded_count for result in results),
            failure_reasons=[reason for result in results for reason in result.failure_reasons],
            details={
                "sources": [
                    result.details
                    for result in results
                    if result.details
                ]
            },
        )

    def as_json(self) -> dict:
        result = asdict(self)
        return result


def error_code(exc: BaseException) -> str:
    if isinstance(exc, httpx.TimeoutException):
        return "HTTP_TIMEOUT"
    if isinstance(exc, httpx.HTTPStatusError):
        return f"HTTP_{exc.response.status_code}"
    if isinstance(exc, httpx.HTTPError):
        return "HTTP_ERROR"
    return type(exc).__name__.upper()


class BaseAdapter(ABC):
    source_code: str  # source_registry.source_code

    def __init__(self, client: httpx.Client) -> None:
        self.client = client
        self._fetched_count: int | None = None
        self._new_count: int | None = None
        self._excluded_count = 0
        self._collect_result: CollectResult | None = None
        self._health_recorded = False

    # ── 서브클래스가 구현 ──────────────────────────────────
    @abstractmethod
    def run(self) -> int:
        """수집·정규화·적재 실행. 반환값 = upsert 된 행 수."""

    # ── 잡 로그 ───────────────────────────────────────────
    def run_logged(self, trigger: str = "CRON") -> CollectResult:
        started = datetime.now(timezone.utc)
        count = 0
        self._fetched_count = None
        self._new_count = None
        self._excluded_count = 0
        self._collect_result = None
        self._health_recorded = False
        try:
            count = self.run()
            fetched_count = self._fetched_count if self._fetched_count is not None else count
            new_count = self._new_count if self._new_count is not None else count
            result = self._collect_result or CollectResult.build(
                attempted_count=1,
                fetched_count=fetched_count,
                succeeded_count=1,
                failed_count=0,
                new_count=new_count,
                excluded_count=self._excluded_count,
            )
        except Exception as exc:
            code = error_code(exc)
            logger.error("[%s] 수집 실패 error_code=%s", self.source_code, code)
            result = CollectResult.build(
                attempted_count=1,
                fetched_count=0,
                succeeded_count=0,
                failed_count=1,
                new_count=0,
                failure_reasons=[FailureReason(self.source_code, None, None, None, code)],
            )
        self._write_job_log(started, result, trigger)
        if not self._health_recorded:
            self._mark_source_health_result(result)
        return result

    def record_collect_stats(
        self, fetched_count: int, new_count: int, excluded_count: int = 0
    ) -> None:
        self._fetched_count = fetched_count
        self._new_count = new_count
        self._excluded_count = excluded_count

    def record_collect_result(self, result: CollectResult, *, health_recorded: bool = False) -> None:
        self._collect_result = result
        self._health_recorded = health_recorded
        self.record_collect_stats(result.fetched_count, result.new_count, result.excluded_count)

    def _write_job_log(
        self, started: datetime, result: CollectResult, trigger: str = "CRON",
    ) -> None:
        reason = self._failure_summary(result)
        with get_conn() as conn:
            conn.execute(
                """
                INSERT INTO collect_job_log
                    (source_code, status, fetched_count, new_count, duplicate_count,
                     failure_reason, started_at, finished_at, trigger,
                     attempted_count, succeeded_count, failed_count, excluded_count,
                     failure_reasons, details_json)
                VALUES (%s, %s, %s, %s, %s, %s, %s, now(), %s,
                        %s, %s, %s, %s, %s, %s)
                """,
                (
                    self.source_code, result.status, result.fetched_count, result.new_count,
                    result.duplicate_count, reason, started, trigger,
                    result.attempted_count, result.succeeded_count, result.failed_count,
                    result.excluded_count,
                    psycopg_json([asdict(item) for item in result.failure_reasons]),
                    psycopg_json(result.details),
                ),
            )

    @staticmethod
    def _failure_summary(result: CollectResult) -> str | None:
        if not result.failure_reasons:
            return None
        first = result.failure_reasons[0]
        scope = "/".join(part for part in (first.endpoint, first.region, first.period) if part)
        prefix = f"{result.failed_count}/{result.attempted_count} scopes failed"
        return f"{prefix}: {scope or first.adapter}:{first.error_code}"[:300]

    # display_available 전환 규칙(계약 명세): 연속 실패 3회 시 false, 성공 시 true.
    DISPLAY_UNAVAILABLE_AFTER = 3

    def _mark_source_health(
        self, ok: bool, reason: str | None = None, source_code: str | None = None
    ) -> None:
        result = CollectResult.build(
            attempted_count=1,
            fetched_count=0,
            succeeded_count=1 if ok else 0,
            failed_count=0 if ok else 1,
            new_count=0,
            failure_reasons=(
                [] if ok else [FailureReason(source_code or self.source_code, None, None, None, reason or "FAILED")]
            ),
        )
        self._mark_source_health_result(result, source_code)

    def _mark_source_health_result(
        self, result: CollectResult, source_code: str | None = None
    ) -> None:
        code = source_code or self.source_code
        reason = self._failure_summary(result)
        scopes = psycopg_json([asdict(item) for item in result.failure_reasons])
        with get_conn() as conn:
            if result.status == "SUCCESS":
                conn.execute(
                    """
                    INSERT INTO source_health_status
                        (source_code, last_success_at, consecutive_failure_count,
                         display_available, last_status, last_failure_scope)
                    VALUES (%s, now(), 0, true, 'SUCCESS', '[]'::jsonb)
                    ON CONFLICT (source_code) DO UPDATE
                        SET last_success_at = now(),
                            last_failure_at = NULL,
                            last_failure_reason = NULL,
                            consecutive_failure_count = 0,
                            display_available = true,
                            last_status = 'SUCCESS',
                            last_failure_scope = '[]'::jsonb
                    """,
                    (code,),
                )
            elif result.status == "PARTIAL":
                conn.execute(
                    """
                    INSERT INTO source_health_status
                        (source_code, last_success_at, last_failure_at, last_failure_reason,
                         consecutive_failure_count, display_available, last_status,
                         last_partial_at, last_failure_scope)
                    VALUES (%s, now(), now(), %s, 0, true, 'PARTIAL', now(), %s)
                    ON CONFLICT (source_code) DO UPDATE
                        SET last_success_at=now(), last_failure_at=now(),
                            last_failure_reason=EXCLUDED.last_failure_reason,
                            consecutive_failure_count=0, display_available=true,
                            last_status='PARTIAL', last_partial_at=now(),
                            last_failure_scope=EXCLUDED.last_failure_scope
                    """,
                    (code, reason, scopes),
                )
            else:
                conn.execute(
                    """
                    INSERT INTO source_health_status
                        (source_code, last_failure_at, last_failure_reason,
                         consecutive_failure_count, display_available, last_status,
                         last_failure_scope)
                    VALUES (%s, now(), %s, 1, true, 'FAILED', %s)
                    ON CONFLICT (source_code) DO UPDATE
                        SET last_failure_at = now(),
                            last_failure_reason = EXCLUDED.last_failure_reason,
                            consecutive_failure_count = source_health_status.consecutive_failure_count + 1,
                            display_available = source_health_status.consecutive_failure_count + 1 < %s,
                            last_status = 'FAILED',
                            last_failure_scope = EXCLUDED.last_failure_scope
                    """,
                    (code, reason, scopes, self.DISPLAY_UNAVAILABLE_AFTER),
                )

    # ── 공통 유틸 ─────────────────────────────────────────
    def emit_event(
        self,
        conn,
        event_type: str,
        ref_type: str,
        ref_id: int,
        gu_name: str | None,
        bjd_code: str | None,
        base_score: int,
        dedup_hash: str,
        scheduled_at: str | None = None,
    ) -> None:
        """domain_event 발행 (중복 무시). dedup_hash는 64자로 해싱."""
        require_contract_value("event_type", event_type, EVENT_TYPES)
        dedup_hash = hashlib.sha256(dedup_hash.encode()).hexdigest()
        conn.execute(
            """
            INSERT INTO domain_event
                (event_type, ref_type, ref_id, gu_name, bjd_code,
                 base_score, dedup_hash, scheduled_at)
            VALUES (%s, %s, %s, %s, %s, %s, %s, COALESCE(%s::timestamptz, now()))
            ON CONFLICT (dedup_hash) DO NOTHING
            """,
            (
                event_type, ref_type, ref_id, gu_name, bjd_code,
                base_score, dedup_hash,
                scheduled_at,
            ),
        )

    def save_raw(self, conn, payload: dict, source_code: str | None = None) -> None:
        conn.execute(
            "INSERT INTO raw_payload (source_code, payload) VALUES (%s, %s)",
            (source_code or self.source_code, psycopg_json(payload)),
        )


def psycopg_json(obj):
    from psycopg.types.json import Jsonb
    return Jsonb(obj)
