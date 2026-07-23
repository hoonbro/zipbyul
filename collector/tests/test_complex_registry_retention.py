"""V34 단지 레지스트리 writer와 collector 보존기간 회귀 테스트."""

from datetime import date
from uuid import uuid4

from jipbyul_collector import retention
from jipbyul_collector.normalize import complex_registry, transaction


def _upsert(conn, *, day: int, price: int, key: str, cancelled: bool = False) -> bool:
    return transaction.upsert_transaction(
        conn=conn,
        source_code="MOLIT_APT_TRADE",
        bjd_code="1168000000",
        gu_name="강남구",
        dong_name="역삼동",
        complex_name="테스트 아파트 1차",
        trade_type="SALE",
        area_m2=84.9,
        floor=10,
        price_manwon=price,
        contract_year=2026,
        contract_month=7,
        contract_day=day,
        rgst_date_str=None,
        emitter=lambda *args, **kwargs: None,
        build_year=2020,
        source_item_key=key,
        cancelled=cancelled,
        cancelled_at_str="26.07.20" if cancelled else None,
    )


def test_transaction_writer_refreshes_registry_idempotently(postgres_get_conn):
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
        conn.execute("DELETE FROM housing_complex WHERE gu_name='강남구' AND complex_norm='테스트아파트'")
        conn.execute("DELETE FROM real_estate_transactions WHERE complex_name='테스트 아파트 1차'")
        assert _upsert(conn, day=10, price=100_000, key="registry-1") is True
        assert _upsert(conn, day=10, price=100_000, key="registry-1") is False
        assert _upsert(conn, day=11, price=110_000, key="registry-2") is True
        current = conn.execute(
            "SELECT * FROM housing_complex WHERE gu_name='강남구' AND complex_norm='테스트아파트'"
        ).fetchone()
        assert current["transaction_count"] == 2
        assert current["latest_sale_price_manwon"] == 110_000
        assert current["last_contract_date"] == date(2026, 7, 11)

        assert _upsert(conn, day=11, price=110_000, key="registry-2", cancelled=True) is False
        after_cancel = conn.execute(
            "SELECT * FROM housing_complex WHERE gu_name='강남구' AND complex_norm='테스트아파트'"
        ).fetchone()
        assert after_cancel["transaction_count"] == 1
        assert after_cancel["latest_sale_price_manwon"] == 100_000
        assert after_cancel["last_contract_date"] == date(2026, 7, 10)


def test_complex_backfill_never_emits_domain_event(monkeypatch, postgres_get_conn):
    monkeypatch.setattr(complex_registry, "get_conn", postgres_get_conn)
    with postgres_get_conn() as conn:
        before = conn.execute("SELECT count(*) AS n FROM domain_event").fetchone()["n"]
    count = complex_registry.backfill_housing_complexes()
    with postgres_get_conn() as conn:
        after = conn.execute("SELECT count(*) AS n FROM domain_event").fetchone()["n"]
        registry_count = conn.execute("SELECT count(*) AS n FROM housing_complex").fetchone()["n"]
    assert count == registry_count
    assert after == before


def test_collector_retention_deletes_only_policy_rows_in_limited_batches(
    monkeypatch, postgres_get_conn
):
    monkeypatch.setattr(retention, "get_conn", postgres_get_conn)
    suffix = str(uuid4())
    with postgres_get_conn() as conn:
        conn.execute(
            "UPDATE retention_policy_state SET effective_at=now()-interval '200 days' WHERE singleton_id=1"
        )
        conn.execute(
            """
            INSERT INTO raw_payload(source_code, payload, fetched_at)
            VALUES ('RETENTION_TEST', %s::jsonb, now()-interval '130 days'),
                   ('RETENTION_TEST', %s::jsonb, now()-interval '250 days')
            """,
            ('{"id":"eligible-' + suffix + '"}', '{"id":"legacy-' + suffix + '"}'),
        )
        conn.execute(
            """
            INSERT INTO domain_event
                (event_type, ref_type, ref_id, status, created_at, terminal_at, dedup_hash)
            VALUES
                ('TEST', 'RETENTION', 1, 'CANCELLED', now()-interval '100 days',
                 now()-interval '100 days', %s),
                ('TEST', 'RETENTION', 2, 'CANCELLED', now()-interval '250 days',
                 now()-interval '250 days', %s)
            """,
            ("eligible-" + suffix, "legacy-" + suffix),
        )

    result = retention.run_collector_retention(batch_size=1)

    assert result.domain_events == 1
    assert result.raw_payloads == 1
    assert result.legacy_candidates >= 2
    with postgres_get_conn() as conn:
        raw_ids = conn.execute(
            "SELECT payload->>'id' AS id FROM raw_payload WHERE source_code='RETENTION_TEST'"
        ).fetchall()
        event_keys = conn.execute(
            "SELECT dedup_hash FROM domain_event WHERE ref_type='RETENTION'"
        ).fetchall()
    assert {row["id"] for row in raw_ids} == {"legacy-" + suffix}
    assert {row["dedup_hash"] for row in event_keys} == {"legacy-" + suffix}

    with postgres_get_conn() as conn:
        conn.execute(
            "DELETE FROM raw_payload WHERE source_code='RETENTION_TEST' AND payload->>'id' LIKE %s",
            ("%" + suffix,),
        )
        conn.execute("DELETE FROM domain_event WHERE dedup_hash LIKE %s", ("%" + suffix,))
        conn.execute(
            "UPDATE retention_policy_state SET effective_at=now(), updated_at=now() WHERE singleton_id=1"
        )


def test_missing_active_digest_cursor_blocks_done_event_deletion(monkeypatch, postgres_get_conn):
    monkeypatch.setattr(retention, "get_conn", postgres_get_conn)
    user_id = uuid4()
    event_key = "missing-cursor-" + str(uuid4())
    with postgres_get_conn() as conn:
        conn.execute(
            "UPDATE retention_policy_state SET effective_at=now()-interval '200 days' WHERE singleton_id=1"
        )
        sequence = conn.execute(
            """
            UPDATE notification_fanout_sequence
            SET last_value=last_value+1, updated_at=now()
            WHERE singleton_id=1 RETURNING last_value
            """
        ).fetchone()["last_value"]
        conn.execute(
            "INSERT INTO anonymous_users(anonymous_id, created_at) VALUES (%s, now()-interval '2 days')",
            (user_id,),
        )
        conn.execute(
            """
            INSERT INTO user_preferences(anonymous_id, daily_digest_enabled, updated_at)
            VALUES (%s, true, now()-interval '2 days')
            """,
            (user_id,),
        )
        conn.execute(
            """
            INSERT INTO domain_event
                (event_type, ref_type, ref_id, status, created_at, terminal_at,
                 fanout_seq, dedup_hash)
            VALUES ('TEST', 'RETENTION', 3, 'DONE', now()-interval '100 days',
                    now()-interval '100 days', %s, %s)
            """,
            (sequence, event_key),
        )

    result = retention.run_collector_retention()

    assert result.lagging_digest_users >= 1
    with postgres_get_conn() as conn:
        assert conn.execute(
            "SELECT count(*) AS n FROM domain_event WHERE dedup_hash=%s", (event_key,)
        ).fetchone()["n"] == 1
        conn.execute("DELETE FROM domain_event WHERE dedup_hash=%s", (event_key,))
        conn.execute("DELETE FROM user_preferences WHERE anonymous_id=%s", (user_id,))
        conn.execute("DELETE FROM anonymous_users WHERE anonymous_id=%s", (user_id,))
        conn.execute(
            "UPDATE retention_policy_state SET effective_at=now(), updated_at=now() WHERE singleton_id=1"
        )
