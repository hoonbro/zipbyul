"""Phase 1 known-at revision writer 회귀 테스트."""

from uuid import uuid4

from jipbyul_collector.normalize import announcement_unit, market_index, transaction


def test_presale_keeps_reported_total_without_normalizing(postgres_get_conn):
    key = f"phase1-presale-{uuid4()}"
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
        transaction.upsert_transaction(
            conn=conn,
            source_code="MOLIT_APT_PRESALE",
            bjd_code="1168000000",
            gu_name="강남구",
            dong_name="역삼동",
            complex_name="Phase 1 분양권",
            trade_type="PRESALE",
            area_m2=84.9,
            floor=10,
            price_manwon=150_000,
            contract_year=2026,
            contract_month=7,
            contract_day=1,
            rgst_date_str=None,
            emitter=lambda *args, **kwargs: None,
            source_item_key=key,
        )
        transaction.upsert_transaction(
            conn=conn,
            source_code="MOLIT_APT_PRESALE",
            bjd_code="1168000000",
            gu_name="강남구",
            dong_name="역삼동",
            complex_name="Phase 1 분양권",
            trade_type="PRESALE",
            area_m2=84.9,
            floor=10,
            price_manwon=150_000,
            contract_year=2026,
            contract_month=7,
            contract_day=1,
            rgst_date_str=None,
            emitter=lambda *args, **kwargs: None,
            source_item_key=key,
        )

        result = conn.execute(
            """
            SELECT revision.revision_no, revision.property_interest,
                   component.total_reported_price_manwon,
                   component.normalized_right_price_manwon,
                   component.market_price_coverage,
                   component.component_reconciliation_status
            FROM transaction_revision revision
            JOIN transaction_price_component component
              ON component.transaction_revision_id = revision.id
            JOIN real_estate_transactions tx
              ON tx.id = revision.transaction_id
            WHERE tx.source_item_key = %s
            """,
            (key,),
        ).fetchone()
        revision_count = conn.execute(
            """
            SELECT count(*) AS count
            FROM transaction_revision revision
            JOIN real_estate_transactions tx ON tx.id = revision.transaction_id
            WHERE tx.source_item_key = %s
            """,
            (key,),
        ).fetchone()["count"]

        assert dict(result) == {
            "revision_no": 1,
            "property_interest": "UNKNOWN",
            "total_reported_price_manwon": 150_000,
            "normalized_right_price_manwon": None,
            "market_price_coverage": "TOTAL_REPORTED_RIGHT_PRICE",
            "component_reconciliation_status": "NOT_CHECKED",
        }
        assert revision_count == 1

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
        conn.execute(
            "DELETE FROM real_estate_transactions WHERE source_item_key = %s",
            (key,),
        )
        conn.execute(
            """
            DELETE FROM housing_complex
            WHERE gu_name = '강남구' AND complex_norm = 'phase1분양권'
            """
        )


def test_announcement_unit_revision_tracks_only_material_unit_change(
    monkeypatch, postgres_get_conn
):
    source_ref_id = f"phase1-unit-{uuid4()}"
    monkeypatch.setattr(announcement_unit, "get_conn", postgres_get_conn)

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
                     announcement_unit_revision
            """
        )
        announcement_id = conn.execute(
            """
            INSERT INTO housing_announcements
                (source_code, source_ref_id, dedup_hash, property_type)
            VALUES ('APPLYHOME_APT', %s, %s, 'APARTMENT')
            RETURNING id
            """,
            (
                source_ref_id,
                announcement_unit._make_hash("APPLYHOME_APT", source_ref_id),
            ),
        ).fetchone()["id"]

    original = {
        "house_type": "084.9000A",
        "area_m2": 84.9,
        "supply_count": 10,
        "supply_amount_manwon": 100_000,
    }
    assert announcement_unit.upsert_units("APPLYHOME_APT", source_ref_id, [original]) == 1
    assert announcement_unit.upsert_units(
        "APPLYHOME_APT",
        source_ref_id,
        [{**original, "supply_amount_manwon": 110_000}],
    ) == 1
    assert announcement_unit.upsert_units(
        "APPLYHOME_APT",
        source_ref_id,
        [{**original, "supply_count": 11, "supply_amount_manwon": 110_000}],
    ) == 1

    with postgres_get_conn() as conn:
        revisions = conn.execute(
            """
            SELECT revision_no, supply_count
            FROM announcement_unit_revision
            WHERE announcement_id = %s
            ORDER BY revision_no
            """,
            (announcement_id,),
        ).fetchall()
        assert [dict(revision) for revision in revisions] == [
            {"revision_no": 1, "supply_count": 10},
            {"revision_no": 2, "supply_count": 11},
        ]

        conn.execute(
            """
            TRUNCATE margin_evaluation_publication_current,
                     margin_evaluation_publication,
                     margin_evaluation_comparable,
                     margin_evaluation_snapshot,
                     margin_evaluation_subject,
                     margin_evaluation_announcement,
                     margin_evaluation_batch,
                     announcement_unit_revision
            """
        )
        conn.execute("DELETE FROM announcement_unit WHERE announcement_id = %s", (announcement_id,))
        conn.execute("DELETE FROM housing_announcements WHERE id = %s", (announcement_id,))


def test_market_index_correction_appends_known_at_revision(postgres_get_conn):
    index_code = "HOUSE_PRICE_OUTLOOK_SEOUL_CSI"
    base_month = "2099-12"
    with postgres_get_conn() as conn:
        conn.execute("TRUNCATE market_index_revision")
        conn.execute(
            "DELETE FROM market_index_snapshots WHERE index_code = %s AND base_month = %s",
            (index_code, base_month),
        )

        assert market_index.upsert_snapshot(
            conn, index_code, base_month, 100.0, lambda *args, **kwargs: None
        )
        assert not market_index.upsert_snapshot(
            conn, index_code, base_month, 100.0, lambda *args, **kwargs: None
        )
        assert not market_index.upsert_snapshot(
            conn, index_code, base_month, 101.0, lambda *args, **kwargs: None
        )

        revisions = conn.execute(
            """
            SELECT revision_no, value, supersedes_revision_id IS NOT NULL AS supersedes
            FROM market_index_revision
            WHERE index_code = %s AND base_month = %s
            ORDER BY revision_no
            """,
            (index_code, base_month),
        ).fetchall()
        assert [dict(revision) for revision in revisions] == [
            {"revision_no": 1, "value": 100, "supersedes": False},
            {"revision_no": 2, "value": 101, "supersedes": True},
        ]

        conn.execute("TRUNCATE market_index_revision")
        conn.execute(
            "DELETE FROM market_index_snapshots WHERE index_code = %s AND base_month = %s",
            (index_code, base_month),
        )
