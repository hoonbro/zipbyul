"""수동 collection job의 하위 adapter 실패 전파 PostgreSQL 회귀 테스트."""
import sys
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).parents[1]))  # collect.py 임포트용

import collect  # noqa: E402
from jipbyul_collector.adapters.base import BaseAdapter  # noqa: E402


class FailingAdapter(BaseAdapter):
    source_code = "BROKEN"

    def run(self) -> int:
        raise RuntimeError("adapter failure")


def test_invalid_source_filter_returns_failed_result(monkeypatch):
    monkeypatch.setattr(collect, "_ADAPTERS", {"known": FailingAdapter})

    result = collect.run_all("missing")

    assert result.status == "FAILED"
    assert result.attempted_count == 0
    assert result.failure_reasons[0].error_code == "INVALID_SOURCE_FILTER"


def test_manual_job_is_failed_when_selected_adapter_fails(monkeypatch, postgres_get_conn):
    """run_logged의 FAILED 결과가 상위 수동 job과 구조화 결과에 전파된다."""
    with postgres_get_conn() as conn:
        conn.execute("""
                INSERT INTO source_registry (source_code, name, grade, collect_type)
                VALUES ('BROKEN', '실패 재현용', 'A', 'API')
                ON CONFLICT (source_code) DO NOTHING
                """)
        job_id = conn.execute("""
                INSERT INTO collection_job (source)
                VALUES ('broken')
                RETURNING id
                """).fetchone()["id"]

    monkeypatch.setattr(collect, "_ADAPTERS", {"broken": FailingAdapter})
    monkeypatch.setattr("jipbyul_collector.common.db.get_conn", postgres_get_conn)
    monkeypatch.setattr("jipbyul_collector.adapters.base.get_conn", postgres_get_conn)

    collect.drain_collection_jobs()

    with postgres_get_conn() as conn:
        job = conn.execute(
            "SELECT status, result_json FROM collection_job WHERE id = %s", (job_id,)
        ).fetchone()
        adapter_status = conn.execute("""
                SELECT status
                FROM collect_job_log
                WHERE source_code = 'BROKEN'
                ORDER BY id DESC
                LIMIT 1
                """).fetchone()["status"]

    assert adapter_status == "FAILED"
    assert job["status"] == "FAILED"
    assert job["result_json"]["failed_count"] == 1
    assert job["result_json"]["failure_reasons"][0]["error_code"] == "RUNTIMEERROR"


def test_manual_margin_shadow_job_uses_database_boundary(monkeypatch, postgres_get_conn):
    with postgres_get_conn() as conn:
        job_id = conn.execute("""
                INSERT INTO collection_job (source)
                VALUES ('margin_shadow')
                RETURNING id
                """).fetchone()["id"]

    monkeypatch.setattr(
        collect,
        "run_margin_shadow",
        lambda: SimpleNamespace(attempted_count=2, completed_count=2, failed_count=0),
    )
    monkeypatch.setattr("jipbyul_collector.common.db.get_conn", postgres_get_conn)

    collect.drain_collection_jobs()

    with postgres_get_conn() as conn:
        job = conn.execute(
            "SELECT status, result_json FROM collection_job WHERE id=%s", (job_id,)
        ).fetchone()

    assert job["status"] == "SUCCESS"
    assert job["result_json"]["details"] == {
        "attemptedCount": 2,
        "completedCount": 2,
        "failedCount": 0,
    }
