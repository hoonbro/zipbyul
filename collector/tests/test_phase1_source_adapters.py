"""Phase 1 source adapter, identity candidate, review command 회귀 테스트."""

import json
from datetime import date
from pathlib import Path
from uuid import uuid4

import httpx
import pytest

from jipbyul_collector.adapters import juso_coordinate, reb_complex, rone
from jipbyul_collector.adapters.base import psycopg_json
from jipbyul_collector.adapters.juso_coordinate import JusoCoordinateAdapter
from jipbyul_collector.adapters.reb_complex import RebComplexIdentityAdapter
from jipbyul_collector.adapters.rone import RoneAptSaleIndexAdapter
from jipbyul_collector.normalize import phase1_identity
from jipbyul_collector.review_command import drain_one_margin_review_command

FIXTURES = Path(__file__).parents[1] / "fixtures"


def _fixture(name: str) -> dict:
    return json.loads((FIXTURES / name).read_text(encoding="utf-8"))


def test_reb_complex_adapter_is_idempotent_and_reports_coordinate_gap(
    monkeypatch, postgres_get_conn
):
    payload = _fixture("reb_complex_identity.json")
    monkeypatch.setattr(reb_complex, "get_conn", postgres_get_conn)

    def handler(request: httpx.Request) -> httpx.Response:
        assert request.url.path.endswith("/getAptInfo")
        assert request.url.params["cond[ADRES::LIKE]"] == "서울"
        return httpx.Response(200, request=request, json=payload)

    with httpx.Client(transport=httpx.MockTransport(handler)) as client:
        first = RebComplexIdentityAdapter(client)
        assert first.run() == 1
        second = RebComplexIdentityAdapter(client)
        assert second.run() == 0

    assert first._collect_result.details["accepted_rows"] == 1
    assert first._collect_result.details["missing_coordinates"] == 1
    assert first._collect_result.details["missing_address"] == 1

    with postgres_get_conn() as conn:
        row = conn.execute(
            """
            SELECT canonical.property_type, revision.bjd_code, revision.display_name,
                   revision.household_count, revision.approval_date,
                   revision.latitude, revision.longitude
            FROM housing_complex_canonical canonical
            JOIN housing_complex_source_alias_revision alias
              ON alias.complex_id=canonical.id
            JOIN housing_complex_revision revision
              ON revision.complex_id=canonical.id
            WHERE alias.source_code='REB_COMPLEX_IDENTITY'
              AND alias.source_complex_key='REB-COMPLEX-0001'
            """
        ).fetchone()
        assert dict(row) == {
            "property_type": "APARTMENT",
            "bjd_code": "1114000000",
            "display_name": "청계 노르웨이숲",
            "household_count": 404,
            "approval_date": row["approval_date"],
            "latitude": None,
            "longitude": None,
        }
        assert row["approval_date"].isoformat() == "2028-07-31"
        assert conn.execute(
            """
            SELECT count(*) AS count
            FROM housing_complex_revision revision
            JOIN housing_complex_source_alias_revision alias
              ON alias.complex_id=revision.complex_id
            WHERE alias.source_complex_key='REB-COMPLEX-0001'
            """
        ).fetchone()["count"] == 1


def test_juso_coordinate_adapter_requires_pnu_match_and_appends_wgs84_revision(
    monkeypatch, postgres_get_conn
):
    reb_payload = _fixture("reb_complex_identity.json")
    search_payload = _fixture("juso_address_search.json")
    coordinate_payload = _fixture("juso_coordinate.json")
    monkeypatch.setattr(reb_complex, "get_conn", postgres_get_conn)
    monkeypatch.setattr(phase1_identity, "get_conn", postgres_get_conn)
    monkeypatch.setattr(juso_coordinate, "get_conn", postgres_get_conn)
    monkeypatch.setattr(juso_coordinate, "JUSO_SEARCH_KEY", "search-fixture-key")
    monkeypatch.setattr(juso_coordinate, "JUSO_COORD_KEY", "coord-fixture-key")
    monkeypatch.setattr(juso_coordinate, "JUSO_COORD_BATCH_SIZE", 10)
    monkeypatch.setattr(juso_coordinate, "_wait_for_coordinate_request_slot", lambda: None)

    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path.endswith("/getAptInfo"):
            return httpx.Response(200, request=request, json=reb_payload)
        if request.url.path.endswith("/addrLinkApi.do"):
            assert request.url.params["confmKey"] == "search-fixture-key"
            assert request.url.params["keyword"] == "서울특별시 중구 황학동 1756"
            return httpx.Response(200, request=request, json=search_payload)
        if request.url.path.endswith("/addrCoordApi.do"):
            assert request.url.params["confmKey"] == "coord-fixture-key"
            assert request.url.params["admCd"] == "1114016500"
            assert request.url.params["udrtYn"] == "0"
            return httpx.Response(200, request=request, json=coordinate_payload)
        raise AssertionError(f"unexpected path: {request.url.path}")

    with httpx.Client(transport=httpx.MockTransport(handler)) as client:
        RebComplexIdentityAdapter(client).run()
        first = JusoCoordinateAdapter(client)
        assert first.run() == 1
        second = JusoCoordinateAdapter(client)
        assert second.run() == 0

    assert first._collect_result.status == "SUCCESS"
    assert first._collect_result.details["matched_rows"] == 1
    assert first._collect_result.details["evaluation_eligible"] is False
    assert second._collect_result.status == "SUCCESS"
    assert second._collect_result.details["eligible_rows"] == 0

    with postgres_get_conn() as conn:
        revisions = conn.execute(
            """
            SELECT revision.latitude, revision.longitude, revision.identity_status,
                   revision.identity_source, revision.location IS NOT NULL AS has_location
            FROM housing_complex_revision revision
            JOIN housing_complex_source_alias_revision alias
              ON alias.complex_id=revision.complex_id
            WHERE alias.source_complex_key='REB-COMPLEX-0001'
            ORDER BY revision.id
            """
        ).fetchall()
        assert len(revisions) == 2
        assert revisions[0]["latitude"] is None
        assert float(revisions[1]["latitude"]) == 37.566216
        assert float(revisions[1]["longitude"]) == 126.979121
        assert revisions[1]["identity_status"] == "UNVERIFIED"
        assert revisions[1]["identity_source"] == "JUSO_COORDINATE"
        assert revisions[1]["has_location"]
        geocode = conn.execute(
            """
            SELECT status, attempt_count, matched_address_key, last_error_code
            FROM housing_complex_geocode_status
            WHERE complex_id=%s
            """,
            (
                conn.execute(
                    """
                    SELECT complex_id
                    FROM housing_complex_source_alias_revision
                    WHERE source_complex_key='REB-COMPLEX-0001'
                    """
                ).fetchone()["complex_id"],
            ),
        ).fetchone()
        assert dict(geocode) == {
            "status": "MATCHED",
            "attempt_count": 1,
            "matched_address_key": "1114016500:111403101013:0:400:0",
            "last_error_code": None,
        }


def test_juso_error_preserves_official_code():
    payload = {
        "results": {
            "common": {"errorCode": "E0001", "errorMessage": "invalid key"},
            "juso": [],
        }
    }

    with pytest.raises(juso_coordinate.JusoApiError) as raised:
        juso_coordinate._response_rows(payload, "search")

    assert raised.value.endpoint == "search"
    assert raised.value.code == "E0001"


def test_rone_adapter_replays_fixture_and_appends_only_material_correction(
    monkeypatch, postgres_get_conn
):
    payload = _fixture("rone_apt_sale_index.json")
    current_payload = {"value": payload}
    monkeypatch.setattr(rone, "get_conn", postgres_get_conn)
    monkeypatch.setattr(rone, "RONE_KEY", "fixture-key")
    monkeypatch.setattr(rone, "_month_identifiers", lambda: ("202501", "202502"))

    def handler(request: httpx.Request) -> httpx.Response:
        assert request.url.path.endswith("/SttsApiTblData.do")
        assert request.url.params["STATBL_ID"] == "A_2024_00045"
        assert request.url.params["DTACYCLE_CD"] == "MM"
        requested_month = request.url.params["WRTTIME_IDTFR_ID"]
        filtered = json.loads(json.dumps(current_payload["value"]))
        filtered["SttsApiTblData"][1]["row"] = [
            row
            for row in filtered["SttsApiTblData"][1]["row"]
            if row["WRTTIME_IDTFR_ID"] == requested_month
        ]
        return httpx.Response(200, request=request, json=filtered)

    with httpx.Client(transport=httpx.MockTransport(handler)) as client:
        assert RoneAptSaleIndexAdapter(client).run() == 4
        assert RoneAptSaleIndexAdapter(client).run() == 0
        corrected = json.loads(json.dumps(payload))
        corrected["SttsApiTblData"][1]["row"][0]["DTA_VAL"] = "98.812345678"
        current_payload["value"] = corrected
        correction_run = RoneAptSaleIndexAdapter(client)
        assert correction_run.run() == 0

    assert correction_run._collect_result.details["corrections_appended"] == 1
    assert correction_run._collect_result.details["published_at_available"] is False
    assert correction_run._collect_result.details["requested_months"] == [
        "202501",
        "202502",
    ]
    assert correction_run._collect_result.details["observed_month_count"] == 2
    assert correction_run._collect_result.details["complete_month_count"] == 0
    assert correction_run._collect_result.details["unit_names"] == ["2024.1=100"]
    assert correction_run._collect_result.details["evaluation_eligible"] is False

    with postgres_get_conn() as conn:
        snapshot = conn.execute(
            """
            SELECT value, band
            FROM market_index_snapshots
            WHERE index_code='RONE_APT_SALE_11680' AND base_month='2025-01'
            """
        ).fetchone()
        assert float(snapshot["value"]) == 98.812346
        assert snapshot["band"] is None
        revisions = conn.execute(
            """
            SELECT revision_no, value, published_at,
                   supersedes_revision_id IS NOT NULL AS supersedes
            FROM market_index_revision
            WHERE index_code='RONE_APT_SALE_11680' AND base_month='2025-01'
            ORDER BY revision_no
            """
        ).fetchall()
        assert [
            {
                **dict(row),
                "value": float(row["value"]),
            }
            for row in revisions
        ] == [
            {
                "revision_no": 1,
                "value": 98.712346,
                "published_at": None,
                "supersedes": False,
            },
            {
                "revision_no": 2,
                "value": 98.812346,
                "published_at": None,
                "supersedes": True,
            },
        ]


def test_rone_month_identifiers_end_at_previous_month():
    identifiers = rone._month_identifiers(date(2026, 1, 20), count=4)

    assert identifiers == ("202509", "202510", "202511", "202512")


def test_rone_result_error_preserves_official_code(
    monkeypatch, postgres_get_conn
):
    monkeypatch.setattr(rone, "get_conn", postgres_get_conn)
    monkeypatch.setattr(rone, "RONE_KEY", "fixture-key")
    monkeypatch.setattr(rone, "_month_identifiers", lambda: ("202501",))

    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            request=request,
            json={"RESULT": {"CODE": "INFO-200", "MESSAGE": "no rows"}},
        )

    with httpx.Client(transport=httpx.MockTransport(handler)) as client:
        adapter = RoneAptSaleIndexAdapter(client)
        assert adapter.run() == 0

    result = adapter._collect_result
    assert result.status == "FAILED"
    assert result.failure_reasons[0].error_code == "RONE_INFO_200"
    assert result.details["failed_months"] == ["202501"]


def test_project_candidate_requires_review_command_before_verified_crosswalk(
    monkeypatch, postgres_get_conn
):
    monkeypatch.setattr(phase1_identity, "get_conn", postgres_get_conn)
    import jipbyul_collector.review_command as review_command

    monkeypatch.setattr(review_command, "get_conn", postgres_get_conn)
    suffix = uuid4().hex[:10]
    source_ref_1 = f"PROJECT-{suffix}-1"
    source_ref_2 = f"PROJECT-{suffix}-2"
    address = f"서울특별시 강남구 역삼동 {suffix}번지 일원"
    official_key = f"REB-PROJECT-{suffix}"

    with postgres_get_conn() as conn:
        for source_ref in (source_ref_1, source_ref_2):
            conn.execute(
                """
                    INSERT INTO housing_announcements
                        (source_code, source_ref_id, pblanc_no, title, gu_name,
                         summary_json, dedup_hash, property_type)
                    VALUES ('APPLYHOME_UNRANKED', %s, %s, %s, '강남구',
                            '{}'::jsonb, %s, 'APARTMENT')
                """,
                (
                    source_ref,
                    source_ref,
                    f"골든 프로젝트 {suffix}",
                    f"phase1-project-{source_ref}",
                ),
            )
        complex_result = phase1_identity.upsert_official_complex(
            conn,
            {
                "COMPLEX_PK": official_key,
                "PNU": "1168010100123450000",
                "ADRES": address,
                "COMPLEX_NM1": f"골든 프로젝트 {suffix}",
                "COMPLEX_GB_CD": "1",
                "UNIT_CNT": "200",
                "USEAPR_DT": "20290131",
            },
        )
        assert complex_result["accepted"]

    first = phase1_identity.upsert_applyhome_project_candidate(
        source_code="APPLYHOME_UNRANKED",
        source_ref_id=source_ref_1,
        house_manage_no=source_ref_1,
        pblanc_no=source_ref_1,
        title=f"골든 프로젝트 {suffix}",
        gu_name="강남구",
        address=address,
        planned_move_in="202901",
    )
    second = phase1_identity.upsert_applyhome_project_candidate(
        source_code="APPLYHOME_UNRANKED",
        source_ref_id=source_ref_2,
        house_manage_no=source_ref_2,
        pblanc_no=source_ref_2,
        title=f"골든 프로젝트 {suffix}(2차)",
        gu_name="강남구",
        address=address,
        planned_move_in="202901",
    )
    assert first["project_id"] == second["project_id"]
    assert first["project_created"]
    assert not second["project_created"]

    with postgres_get_conn() as conn:
        alias_count = conn.execute(
            """
            SELECT count(*) AS count
            FROM housing_project_source_alias_revision
            WHERE project_id=%s
            """,
            (first["project_id"],),
        ).fetchone()["count"]
        assert alias_count == 2
        candidate = conn.execute(
            """
            SELECT id, project_id, complex_id, crosswalk_status
            FROM housing_project_complex_crosswalk_revision
            WHERE project_id=%s AND complex_id=%s
              AND NOT EXISTS (
                SELECT 1 FROM housing_project_complex_crosswalk_revision next_revision
                WHERE next_revision.supersedes_revision_id=
                      housing_project_complex_crosswalk_revision.id
              )
            """,
            (first["project_id"], complex_result["complex_id"]),
        ).fetchone()
        assert candidate["crosswalk_status"] == "UNVERIFIED"
        command_id = conn.execute(
            """
            INSERT INTO margin_review_command
                (command_type, target_type, target_complex_id, target_project_id,
                 expected_revision_id, payload, idempotency_key,
                 requested_by, requested_by_issuer, request_reason)
            VALUES ('PROJECT_COMPLEX_CROSSWALK_REVIEW',
                    'PROJECT_COMPLEX_CROSSWALK', %s, %s, %s, %s, %s,
                    'phase1-reviewer', 'https://issuer.example',
                    'fixture exact-address candidate review')
            RETURNING id
            """,
            (
                complex_result["complex_id"],
                first["project_id"],
                candidate["id"],
                psycopg_json({"decision": "VERIFIED"}),
                f"phase1-crosswalk-{suffix}",
            ),
        ).fetchone()["id"]

    assert drain_one_margin_review_command("phase1-test-worker")

    with postgres_get_conn() as conn:
        command = conn.execute(
            """
            SELECT status, result_json
            FROM margin_review_command
            WHERE id=%s
            """,
            (command_id,),
        ).fetchone()
        assert command["status"] == "DONE"
        assert command["result_json"]["decision"] == "VERIFIED"
        current = conn.execute(
            """
            SELECT crosswalk_status, reviewed_by, supersedes_revision_id
            FROM housing_project_complex_crosswalk_revision
            WHERE project_id=%s AND complex_id=%s
              AND NOT EXISTS (
                SELECT 1 FROM housing_project_complex_crosswalk_revision next_revision
                WHERE next_revision.supersedes_revision_id=
                      housing_project_complex_crosswalk_revision.id
              )
            """,
            (first["project_id"], complex_result["complex_id"]),
        ).fetchone()
        assert current["crosswalk_status"] == "VERIFIED"
        assert current["reviewed_by"] == "https://issuer.example:phase1-reviewer"
        assert current["supersedes_revision_id"] == candidate["id"]
