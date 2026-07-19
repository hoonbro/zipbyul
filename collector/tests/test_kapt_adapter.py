"""K-apt 단지 목록·기본정보 수집 회귀 테스트."""

import httpx

from jipbyul_collector.adapters import kapt
from jipbyul_collector.adapters.kapt import KaptBasicAdapter


def test_kapt_updates_only_uniquely_matched_apartment(monkeypatch, postgres_get_conn):
    monkeypatch.setattr(kapt, "get_conn", postgres_get_conn)
    with postgres_get_conn() as conn:
        conn.execute("DELETE FROM real_estate_transactions WHERE dedup_hash='kapt-test-tx'")
        conn.execute(
            "DELETE FROM housing_complex WHERE gu_name='강남구' AND complex_norm='세대수테스트'"
        )
        conn.execute(
            """
            INSERT INTO real_estate_transactions
                (source_code, bjd_code, gu_name, dong_name, complex_name, trade_type,
                 contract_date, contract_month, dedup_hash)
            VALUES ('MOLIT_APT_TRADE', '1168000000', '강남구', '역삼동',
                    '세대수 테스트 1차', 'SALE', current_date,
                    to_char(current_date, 'YYYY-MM'), 'kapt-test-tx')
            """
        )
        complex_id = conn.execute(
            """
            INSERT INTO housing_complex
                (gu_name, complex_norm, display_name, dong_name,
                 transaction_count, source_count)
            VALUES ('강남구', '세대수테스트', '세대수 테스트 1차', '역삼동', 1, 1)
            RETURNING id
            """
        ).fetchone()["id"]

    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path.endswith("/getSidoAptList3"):
            sido_code = request.url.params["sidoCode"]
            items = (
                [{
                    "kaptCode": "A10000001",
                    "kaptName": "세대수 테스트 1차",
                    "bjdCode": "1168010100",
                }]
                if sido_code == "11"
                else []
            )
            return httpx.Response(
                200,
                json={
                    "header": {"resultCode": "00", "resultMsg": "OK"},
                    "body": {
                        "items": items,
                        "pageNo": "1",
                        "numOfRows": "1000",
                        "totalCount": str(len(items)),
                    },
                },
            )
        if request.url.path.endswith("/getAphusBassInfoV4"):
            return httpx.Response(
                200,
                json={
                    "header": {"resultCode": "00", "resultMsg": "OK"},
                    "body": {
                        "item": {
                            "kaptCode": "A10000001",
                            "kaptName": "세대수 테스트 1차",
                            "kaptdaCnt": 0.0,
                            "hoCnt": 120.0,
                            "bjdCode": "1168010100",
                        }
                    },
                },
            )
        raise AssertionError(f"unexpected path: {request.url.path}")

    with httpx.Client(transport=httpx.MockTransport(handler)) as client:
        assert KaptBasicAdapter(client).run() == 1

    with postgres_get_conn() as conn:
        row = conn.execute(
            "SELECT kapt_code, household_count FROM housing_complex WHERE id=%s",
            (complex_id,),
        ).fetchone()
        assert row["kapt_code"] == "A10000001"
        assert row["household_count"] == 120
        assert conn.execute(
            "SELECT count(*) AS n FROM raw_payload WHERE source_code='KAPT_BASIC'"
        ).fetchone()["n"] == 3
        conn.execute("DELETE FROM raw_payload WHERE source_code='KAPT_BASIC'")
        conn.execute("DELETE FROM real_estate_transactions WHERE dedup_hash='kapt-test-tx'")
        conn.execute("DELETE FROM housing_complex WHERE id=%s", (complex_id,))
