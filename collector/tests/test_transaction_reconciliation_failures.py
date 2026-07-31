"""V31 이전 실거래 multiplicity·취소 reconciliation 결함 재현."""
from datetime import date
from xml.etree.ElementTree import Element, SubElement, tostring

import httpx
import pytest

from jipbyul_collector.adapters import base, molit
from jipbyul_collector.adapters.molit import MolitAdapter
from jipbyul_collector.normalize.transaction import transaction_fingerprint


def test_identical_source_occurrences_are_preserved_as_two_transactions(
    monkeypatch, postgres_get_conn
):
    """원천 snapshot의 완전히 동일한 두 거래가 현재 dedup_hash로 한 행에 합쳐진다."""
    _prepare_database(monkeypatch, postgres_get_conn)
    item = _active_item()

    with _Adapter([item, dict(item)]) as adapter:
        new_count = adapter._collect_one(
            "MOLIT_APT_TRADE",
            "RTMSDataSvcAptTradeDev",
            "getRTMSDataSvcAptTradeDev",
            "11680",
            "강남구",
            "202505",
            "SALE",
        )

    with postgres_get_conn() as conn:
        transaction_count = conn.execute(
            "SELECT count(*) FROM real_estate_transactions"
        ).fetchone()["count"]
        event_count = conn.execute(
            "SELECT count(*) FROM domain_event WHERE event_type = 'TRANSACTION_NEW'"
        ).fetchone()["count"]

    assert new_count == transaction_count
    assert event_count == transaction_count
    if transaction_count == 1:
        pytest.xfail("V31에서 동일 fingerprint occurrence를 각각 보존할 때 활성화한다")
    assert transaction_count == 2


def test_cancellation_updates_existing_transaction_without_new_event(
    monkeypatch, postgres_get_conn
):
    """cdealDay/cdealType 취소 응답이 현재 정규화에서 무시되는 결함을 재현한다."""
    _prepare_database(monkeypatch, postgres_get_conn)

    with _Adapter([_active_item()]) as adapter:
        assert adapter._collect_one(
            "MOLIT_APT_TRADE",
            "RTMSDataSvcAptTradeDev",
            "getRTMSDataSvcAptTradeDev",
            "11680",
            "강남구",
            "202505",
            "SALE",
        ) == 1

    with _Adapter([_cancelled_item()]) as adapter:
        cancelled_new_count = adapter._collect_one(
            "MOLIT_APT_TRADE",
            "RTMSDataSvcAptTradeDev",
            "getRTMSDataSvcAptTradeDev",
            "11680",
            "강남구",
            "202505",
            "SALE",
        )

    with postgres_get_conn() as conn:
        columns = {
            row["column_name"]
            for row in conn.execute(
                """
                SELECT column_name
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name = 'real_estate_transactions'
                """
            ).fetchall()
        }
        event_count = conn.execute(
            "SELECT count(*) FROM domain_event WHERE event_type = 'TRANSACTION_NEW'"
        ).fetchone()["count"]

        assert cancelled_new_count == 0
        assert event_count == 1
        if "cancelled" not in columns:
            pytest.xfail("V31에서 취소 상태 컬럼과 reconciliation을 추가할 때 활성화한다")

        cancelled = conn.execute(
            "SELECT cancelled FROM real_estate_transactions"
        ).fetchone()["cancelled"]
        revisions = conn.execute(
            """
            SELECT revision_no, source_status, property_type, property_interest
            FROM transaction_revision
            ORDER BY revision_no
            """
        ).fetchall()

    assert cancelled is True
    assert [dict(revision) for revision in revisions] == [
        {
            "revision_no": 1,
            "source_status": "ACTIVE",
            "property_type": "APARTMENT",
            "property_interest": "COMPLETED_OWNERSHIP",
        },
        {
            "revision_no": 2,
            "source_status": "CANCELLED",
            "property_type": "APARTMENT",
            "property_interest": "COMPLETED_OWNERSHIP",
        },
    ]


def test_partial_snapshot_never_cancels_existing_transaction(monkeypatch, postgres_get_conn):
    _prepare_database(monkeypatch, postgres_get_conn)
    with _Adapter([_active_item()]) as adapter:
        assert _collect(adapter) == 1

    partial_payload = _xml_payload([_cancelled_item()], total_count=1001)

    def respond(request: httpx.Request) -> httpx.Response:
        if request.url.params["pageNo"] == "1":
            return httpx.Response(200, request=request, text=partial_payload)
        raise httpx.ReadTimeout("second page timeout", request=request)

    with httpx.Client(transport=httpx.MockTransport(respond)) as client:
        with pytest.raises(httpx.ReadTimeout):
            _collect(MolitAdapter(client))

    with postgres_get_conn() as conn:
        tx = conn.execute(
            "SELECT cancelled FROM real_estate_transactions"
        ).fetchone()
        snapshot = conn.execute(
            """
            SELECT all_pages_succeeded, item_count, page_count
            FROM transaction_source_snapshot
            ORDER BY id DESC LIMIT 1
            """
        ).fetchone()

    assert tx["cancelled"] is False
    assert dict(snapshot) == {
        "all_pages_succeeded": False,
        "item_count": 1,
        "page_count": 1,
    }


def test_occurrence_shrink_is_only_recorded_as_discrepancy(monkeypatch, postgres_get_conn):
    _prepare_database(monkeypatch, postgres_get_conn)
    item = _active_item()
    with _Adapter([item, dict(item)]) as adapter:
        assert _collect(adapter) == 2
    with _Adapter([item]) as adapter:
        assert _collect(adapter) == 0

    with postgres_get_conn() as conn:
        active_count = conn.execute(
            "SELECT count(*) FROM real_estate_transactions WHERE cancelled = false"
        ).fetchone()["count"]
        discrepancy_count = conn.execute(
            "SELECT discrepancy_count FROM transaction_source_snapshot ORDER BY id DESC LIMIT 1"
        ).fetchone()["discrepancy_count"]

    assert active_count == 2
    assert discrepancy_count == 1


def test_new_cancellation_date_updates_lowest_remaining_occurrence(monkeypatch, postgres_get_conn):
    _prepare_database(monkeypatch, postgres_get_conn)
    item = _active_item()
    with _Adapter([item, dict(item)]) as adapter:
        assert _collect(adapter) == 2
    with _Adapter([_cancelled_item()]) as adapter:
        assert _collect(adapter) == 0

    next_cancellation = _cancelled_item()
    next_cancellation["cdealDay"] = "25.08.27"
    with _Adapter([next_cancellation]) as adapter:
        assert _collect(adapter) == 0

    with postgres_get_conn() as conn:
        rows = conn.execute(
            """
            SELECT source_occurrence, cancelled, cancelled_at
            FROM real_estate_transactions ORDER BY source_occurrence
            """
        ).fetchall()
        event_count = conn.execute(
            "SELECT count(*) FROM domain_event WHERE event_type = 'TRANSACTION_NEW'"
        ).fetchone()["count"]

    assert [dict(row) for row in rows] == [
        {"source_occurrence": 1, "cancelled": True, "cancelled_at": date(2025, 8, 26)},
        {"source_occurrence": 2, "cancelled": True, "cancelled_at": date(2025, 8, 27)},
    ]
    assert event_count == 2


def test_first_seen_cancelled_row_is_stored_without_event(monkeypatch, postgres_get_conn):
    _prepare_database(monkeypatch, postgres_get_conn)
    with _Adapter([_cancelled_item()]) as adapter:
        assert _collect(adapter) == 0

    with postgres_get_conn() as conn:
        tx = conn.execute(
            "SELECT cancelled, source_status, source_occurrence FROM real_estate_transactions"
        ).fetchone()
        event_count = conn.execute(
            "SELECT count(*) FROM domain_event WHERE event_type = 'TRANSACTION_NEW'"
        ).fetchone()["count"]

    assert dict(tx) == {
        "cancelled": True,
        "source_status": "CANCELLED",
        "source_occurrence": 1,
    }
    assert event_count == 0


def test_v31_defaults_keep_legacy_insert_active(monkeypatch, postgres_get_conn):
    _prepare_database(monkeypatch, postgres_get_conn)
    with postgres_get_conn() as conn:
        tx = conn.execute(
            """
            INSERT INTO real_estate_transactions
                (source_code, bjd_code, gu_name, trade_type, contract_date, dedup_hash)
            VALUES ('MOLIT_APT_TRADE', '1168000000', '강남구', 'SALE', '2025-05-24', %s)
            RETURNING cancelled, source_status, source_occurrence
            """,
            ("f" * 64,),
        ).fetchone()

    assert dict(tx) == {
        "cancelled": False,
        "source_status": "ACTIVE",
        "source_occurrence": 1,
    }


def test_legacy_occurrence_one_conflict_is_upgraded_without_event(monkeypatch, postgres_get_conn):
    _prepare_database(monkeypatch, postgres_get_conn)
    item = _active_item()
    fingerprint = transaction_fingerprint(
        "1168000000", "서광아파트", 59.67, date(2025, 5, 24), 12, 206000, "SALE"
    )
    with postgres_get_conn() as conn:
        conn.execute(
            """
            INSERT INTO real_estate_transactions
                (source_code, bjd_code, gu_name, dong_name, complex_name, trade_type,
                 area_m2, floor, price_manwon, contract_date, contract_month, dedup_hash)
            VALUES ('MOLIT_APT_TRADE', '1168000000', '강남구', '삼성동', '서광아파트',
                    'SALE', 59.67, 12, 206000, '2025-05-24', '2025-05', %s)
            """,
            (fingerprint,),
        )

    with _Adapter([item]) as adapter:
        assert _collect(adapter) == 0

    with postgres_get_conn() as conn:
        tx = conn.execute(
            "SELECT source_item_key, source_occurrence FROM real_estate_transactions"
        ).fetchone()
        event_count = conn.execute("SELECT count(*) FROM domain_event").fetchone()["count"]

    assert tx["source_item_key"] == fingerprint
    assert tx["source_occurrence"] == 1
    assert event_count == 0


def test_three_month_backfill_disables_transaction_events(monkeypatch, postgres_get_conn):
    _prepare_database(monkeypatch, postgres_get_conn)
    monkeypatch.setattr(molit, "collection_sigungu", lambda: {"11680": "강남구"})
    monkeypatch.setattr(molit, "_recent_months", lambda count: ["202505"])

    with _Adapter([_active_item()]) as adapter:
        adapter._ENDPOINTS = [
            (
                "MOLIT_APT_TRADE",
                "RTMSDataSvcAptTradeDev",
                "getRTMSDataSvcAptTradeDev",
                "SALE",
            )
        ]
        assert adapter.backfill_transactions(3) == 1

    with postgres_get_conn() as conn:
        event_count = conn.execute(
            "SELECT count(*) FROM domain_event WHERE event_type = 'TRANSACTION_NEW'"
        ).fetchone()["count"]

    assert event_count == 0


def _prepare_database(monkeypatch, postgres_get_conn):
    monkeypatch.setattr(base, "get_conn", postgres_get_conn)
    monkeypatch.setattr(molit, "get_conn", postgres_get_conn)
    with postgres_get_conn() as conn:
        conn.execute(
            """
            TRUNCATE margin_evaluation_publication_current,
                     margin_evaluation_publication,
                     margin_evaluation_comparable,
                     margin_evaluation_snapshot,
                     margin_evaluation_subject,
                     margin_evaluation_announcement,
                     margin_evaluation_batch,
                     transaction_price_component, transaction_revision
            """
        )
        conn.execute("DELETE FROM notification_logs")
        conn.execute("DELETE FROM domain_event")
        conn.execute("DELETE FROM real_estate_transactions")
        conn.execute("DELETE FROM transaction_source_snapshot")
        conn.execute(
            "DELETE FROM raw_payload WHERE source_code LIKE 'MOLIT_%'"
        )


class _Adapter:
    def __init__(self, items):
        payload = _xml_payload(items)

        def respond(request: httpx.Request) -> httpx.Response:
            return httpx.Response(200, request=request, text=payload)

        self.client = httpx.Client(transport=httpx.MockTransport(respond))
        self.adapter = MolitAdapter(self.client)

    def __enter__(self):
        return self.adapter

    def __exit__(self, *exc):
        self.client.close()


def _collect(adapter: MolitAdapter) -> int:
    return adapter._collect_one(
        "MOLIT_APT_TRADE",
        "RTMSDataSvcAptTradeDev",
        "getRTMSDataSvcAptTradeDev",
        "11680",
        "강남구",
        "202505",
        "SALE",
    )


def _xml_payload(items: list[dict], total_count: int | None = None) -> str:
    response = Element("response")
    body = SubElement(response, "body")
    item_list = SubElement(body, "items")
    for values in items:
        item = SubElement(item_list, "item")
        for key, value in values.items():
            SubElement(item, key).text = value
    SubElement(body, "totalCount").text = str(total_count if total_count is not None else len(items))
    return tostring(response, encoding="unicode")


def _active_item() -> dict:
    return {
        "aptSeq": "11680-177",
        "aptNm": "서광아파트",
        "aptDong": "102",
        "umdNm": "삼성동",
        "jibun": "2",
        "excluUseAr": "59.67",
        "floor": "12",
        "dealAmount": "206,000",
        "dealYear": "2025",
        "dealMonth": "5",
        "dealDay": "24",
        "buildYear": "1998",
        "dealingGbn": "중개거래",
        "rgstDate": "25.08.27",
        "cdealDay": " ",
        "cdealType": " ",
    }


def _cancelled_item() -> dict:
    item = _active_item()
    item.update({"aptDong": " ", "rgstDate": " ", "cdealDay": "25.08.26", "cdealType": "O"})
    return item
