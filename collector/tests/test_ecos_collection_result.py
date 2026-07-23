"""ECOS 실행 단위 상태와 이벤트 의미 회귀 테스트."""

import httpx

from jipbyul_collector.adapters import base
from jipbyul_collector.adapters.ecos import EcosAdapter


def test_initial_backfill_emits_no_rate_event_and_only_future_csi_latest(
    monkeypatch, postgres_get_conn
):
    _prepare(monkeypatch, postgres_get_conn)
    initial = _months(2025, 1, 12)
    with _client(initial, initial) as client:
        first = EcosAdapter(client).run_logged()

    assert first.status == "SUCCESS"
    with postgres_get_conn() as conn:
        assert conn.execute("SELECT count(*) FROM market_index_snapshots").fetchone()["count"] == 24
        assert conn.execute("SELECT count(*) FROM domain_event").fetchone()["count"] == 0

    shifted = _months(2025, 2, 12)
    with _client(shifted, shifted) as client:
        second = EcosAdapter(client).run_logged()

    assert second.new_count == 2
    with postgres_get_conn() as conn:
        events = conn.execute(
            "SELECT event_type, ref_type FROM domain_event ORDER BY id"
        ).fetchall()

    assert [dict(event) for event in events] == [
        {"event_type": "MARKET_INDEX_UPDATED", "ref_type": "MARKET_INDEX"}
    ]


def test_csi_success_and_base_rate_timeout_is_partial(monkeypatch, postgres_get_conn):
    _prepare(monkeypatch, postgres_get_conn)
    rows = _months(2026, 1, 2)

    def respond(request: httpx.Request) -> httpx.Response:
        if "511Y002" in str(request.url):
            return httpx.Response(200, request=request, json={"StatisticSearch": {"row": rows}})
        raise httpx.ReadTimeout("base rate timeout", request=request)

    with httpx.Client(transport=httpx.MockTransport(respond)) as client:
        result = EcosAdapter(client).run_logged()

    assert result.status == "PARTIAL"
    assert result.attempted_count == 2
    assert result.succeeded_count == 1
    assert result.failed_count == 1
    assert result.failure_reasons[0].endpoint == "BASE_RATE"
    assert result.failure_reasons[0].error_code == "HTTP_TIMEOUT"

    with postgres_get_conn() as conn:
        log = conn.execute(
            """
            SELECT status, failure_reasons FROM collect_job_log
            WHERE source_code='ECOS' ORDER BY id DESC LIMIT 1
            """
        ).fetchone()
        health = conn.execute(
            "SELECT last_status, last_failure_scope FROM source_health_status WHERE source_code='ECOS'"
        ).fetchone()

    assert log["status"] == "PARTIAL"
    assert log["failure_reasons"][0]["endpoint"] == "BASE_RATE"
    assert health["last_status"] == "PARTIAL"
    assert health["last_failure_scope"][0]["error_code"] == "HTTP_TIMEOUT"


def _prepare(monkeypatch, postgres_get_conn):
    monkeypatch.setattr(base, "get_conn", postgres_get_conn)
    monkeypatch.setattr("jipbyul_collector.common.db.get_conn", postgres_get_conn)
    with postgres_get_conn() as conn:
        conn.execute("TRUNCATE market_index_revision")
        conn.execute("DELETE FROM notification_logs")
        conn.execute("DELETE FROM domain_event")
        conn.execute("DELETE FROM market_index_snapshots")
        conn.execute("DELETE FROM collect_job_log WHERE source_code='ECOS'")
        conn.execute("DELETE FROM source_health_status WHERE source_code='ECOS'")
        conn.execute("DELETE FROM raw_payload WHERE source_code='ECOS'")


def _client(csi_rows: list[dict], rate_rows: list[dict]):
    def respond(request: httpx.Request) -> httpx.Response:
        rows = csi_rows if "511Y002" in str(request.url) else rate_rows
        return httpx.Response(200, request=request, json={"StatisticSearch": {"row": rows}})

    return httpx.Client(transport=httpx.MockTransport(respond))


def _months(year: int, month: int, count: int) -> list[dict]:
    rows = []
    for index in range(count):
        current = month + index
        row_year = year + (current - 1) // 12
        row_month = (current - 1) % 12 + 1
        rows.append({"TIME": f"{row_year}{row_month:02d}", "DATA_VALUE": str(100 + index)})
    return rows
