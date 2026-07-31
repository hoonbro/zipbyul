"""단지 identity review command와 실거래 연결의 Collector 적용 회귀 테스트."""

from uuid import uuid4

import jipbyul_collector.review_command as review_command
from jipbyul_collector.adapters.base import psycopg_json


def _unique_name(prefix: str) -> str:
    """정규화가 숫자를 제거하므로 접미사도 글자만 사용한다."""
    suffix = "".join(char for char in uuid4().hex if char.isalpha())[:8]
    return f"{prefix}{suffix}"


def _unique_jibun() -> str:
    """자치구 안에서 유일한 지번이어야 identity급 키로 인정된다."""
    return str(uuid4().int % 900000 + 1000)


def _seed_complex(conn, *, gu_name: str, display_name: str, jibun: str) -> tuple[str, int]:
    """canonical 단지 + 공식 주소(법정동·지번)를 가진 UNVERIFIED head revision을 만든다."""
    complex_id = conn.execute(
        """
        INSERT INTO housing_complex_canonical
            (property_type, identity_status, identity_source)
        VALUES ('APARTMENT', 'UNVERIFIED', 'TEST')
        RETURNING id
        """
    ).fetchone()["id"]
    bjd_code = conn.execute(
        "SELECT bjd_code FROM region_code WHERE gu_name=%s LIMIT 1", (gu_name,)
    ).fetchone()["bjd_code"]
    revision_id = conn.execute(
        """
        INSERT INTO housing_complex_revision
            (complex_id, bjd_code, exact_address, display_name, latitude, longitude,
             approval_date, household_count, identity_status, identity_source, known_at)
        VALUES (%s, %s, %s, %s, 37.5, 127.0, '2020-01-01', 100,
                'UNVERIFIED', 'TEST', now())
        RETURNING id
        """,
        (complex_id, bjd_code, f"서울특별시 {gu_name} 테스트동 {jibun}", display_name),
    ).fetchone()["id"]
    return complex_id, revision_id


def _seed_transaction(conn, *, gu_name: str, complex_name: str, jibun: str | None) -> int:
    suffix = uuid4().hex
    bjd_code = conn.execute(
        "SELECT bjd_code FROM region_code WHERE gu_name=%s LIMIT 1", (gu_name,)
    ).fetchone()["bjd_code"]
    return conn.execute(
        """
        INSERT INTO real_estate_transactions
            (source_code, bjd_code, gu_name, dong_name, jibun, complex_name, trade_type,
             area_m2, price_manwon, contract_date, first_seen_at, dedup_hash, collected_at,
             source_occurrence, source_status, cancelled, property_type,
             property_interest, identity_status)
        VALUES ('MOLIT_APT_TRADE', %s, %s, '테스트동', %s, %s, 'SALE', 84.9, 120000,
                '2026-01-10', now(), %s, now(), 1, 'ACTIVE', false,
                'APARTMENT', 'COMPLETED_OWNERSHIP', 'UNVERIFIED')
        RETURNING id
        """,
        (bjd_code, gu_name, jibun, complex_name, suffix),
    ).fetchone()["id"]


def _issue(conn, complex_id, expected_revision_id, *, decision: str, key: str) -> int:
    return conn.execute(
        """
        INSERT INTO margin_review_command
            (command_type, target_type, target_complex_id, expected_revision_id,
             payload, idempotency_key, requested_by, requested_by_issuer,
             request_reason)
        VALUES ('COMPLEX_IDENTITY_REVIEW', 'COMPLEX', %s, %s, %s, %s,
                'tester', 'admin-console', '주소·사용승인일·세대수 대조 완료')
        RETURNING id
        """,
        (
            complex_id,
            expected_revision_id,
            psycopg_json({"decision": decision}),
            key,
        ),
    ).fetchone()["id"]


def test_verified_command_promotes_revision_and_links_transactions(
    monkeypatch, postgres_get_conn
):
    monkeypatch.setattr(review_command, "get_conn", postgres_get_conn)
    name = _unique_name("집별테스트단지")
    jibun = _unique_jibun()
    with postgres_get_conn() as conn:
        complex_id, revision_id = _seed_complex(
            conn, gu_name="강남구", display_name=name, jibun=jibun
        )
        # 같은 자치구·법정동·지번이면 표기명이 달라도 같은 단지다.
        matching = _seed_transaction(
            conn, gu_name="강남구", complex_name=f"{name} (2차)", jibun=jibun
        )
        # 이름이 같아도 지번이 다르면 다른 단지다 — 붙으면 안 된다.
        other_jibun = _seed_transaction(
            conn, gu_name="강남구", complex_name=name, jibun=_unique_jibun()
        )
        command_id = _issue(
            conn,
            complex_id,
            revision_id,
            decision="VERIFIED",
            key=f"complex-identity-{uuid4().hex}",
        )

    assert review_command.drain_one_margin_review_command("complex-identity-worker")

    with postgres_get_conn() as conn:
        command = conn.execute(
            "SELECT status, result_json FROM margin_review_command WHERE id=%s",
            (command_id,),
        ).fetchone()
        promoted = conn.execute(
            """
            SELECT id, identity_status, identity_source, latitude, household_count,
                   supersedes_revision_id
            FROM housing_complex_revision
            WHERE complex_id=%s AND identity_status='VERIFIED'
            """,
            (complex_id,),
        ).fetchone()
        result = conn.execute(
            "SELECT complex_revision_id FROM margin_review_command_result WHERE command_id=%s",
            (command_id,),
        ).fetchone()
        linked = conn.execute(
            "SELECT complex_id, identity_status FROM real_estate_transactions WHERE id=%s",
            (matching,),
        ).fetchone()
        untouched = conn.execute(
            "SELECT complex_id, identity_status FROM real_estate_transactions WHERE id=%s",
            (other_jibun,),
        ).fetchone()
        revision = conn.execute(
            """
            SELECT complex_id, identity_status
            FROM transaction_revision
            WHERE transaction_id=%s
            ORDER BY revision_no DESC
            LIMIT 1
            """,
            (matching,),
        ).fetchone()

    assert command["status"] == "DONE"
    assert command["result_json"]["linkedTransactionCount"] == 1
    assert command["result_json"]["complexRevisionId"] == promoted["id"]
    # 승격은 head 속성을 승계하고 원천이 아닌 review command를 근거로 남긴다.
    assert promoted["identity_source"] == f"REVIEW_COMMAND:{command_id}"
    assert promoted["household_count"] == 100
    assert promoted["latitude"] is not None
    assert promoted["supersedes_revision_id"] == revision_id
    assert result["complex_revision_id"] == promoted["id"]
    assert str(linked["complex_id"]) == str(complex_id)
    assert linked["identity_status"] == "VERIFIED"
    # 표기명이 같아도 지번이 다르면 연결하지 않는다(마곡엠밸리·목동신시가지 오연결 방지).
    assert untouched["complex_id"] is None
    assert untouched["identity_status"] == "UNVERIFIED"
    assert str(revision["complex_id"]) == str(complex_id)
    assert revision["identity_status"] == "VERIFIED"


def test_rejected_command_does_not_link_transactions(monkeypatch, postgres_get_conn):
    monkeypatch.setattr(review_command, "get_conn", postgres_get_conn)
    name = _unique_name("집별반려단지")
    jibun = _unique_jibun()
    with postgres_get_conn() as conn:
        complex_id, revision_id = _seed_complex(
            conn, gu_name="강남구", display_name=name, jibun=jibun
        )
        transaction_id = _seed_transaction(
            conn, gu_name="강남구", complex_name=name, jibun=jibun
        )
        command_id = _issue(
            conn,
            complex_id,
            revision_id,
            decision="REJECTED",
            key=f"complex-identity-{uuid4().hex}",
        )

    assert review_command.drain_one_margin_review_command("complex-identity-worker")

    with postgres_get_conn() as conn:
        command = conn.execute(
            "SELECT status, result_json FROM margin_review_command WHERE id=%s",
            (command_id,),
        ).fetchone()
        transaction = conn.execute(
            "SELECT complex_id, identity_status FROM real_estate_transactions WHERE id=%s",
            (transaction_id,),
        ).fetchone()

    assert command["status"] == "DONE"
    assert command["result_json"]["decision"] == "REJECTED"
    assert command["result_json"]["linkedTransactionCount"] == 0
    assert transaction["complex_id"] is None
    assert transaction["identity_status"] == "UNVERIFIED"


def _head_revision_id(conn, complex_id) -> int:
    return conn.execute(
        """
        SELECT revision.id FROM housing_complex_revision revision
        WHERE revision.complex_id=%s AND NOT EXISTS (
            SELECT 1 FROM housing_complex_revision next_revision
            WHERE next_revision.supersedes_revision_id=revision.id)
        """,
        (complex_id,),
    ).fetchone()["id"]


def test_revoking_verified_unlinks_transactions(monkeypatch, postgres_get_conn):
    """§17-1.7 정정: 승인을 철회하면 붙었던 실거래 연결이 남지 않아야 한다."""
    monkeypatch.setattr(review_command, "get_conn", postgres_get_conn)
    name = _unique_name("집별정정단지")
    jibun = _unique_jibun()
    with postgres_get_conn() as conn:
        complex_id, revision_id = _seed_complex(
            conn, gu_name="강남구", display_name=name, jibun=jibun
        )
        transaction_id = _seed_transaction(
            conn, gu_name="강남구", complex_name=name, jibun=jibun
        )
        _issue(
            conn,
            complex_id,
            revision_id,
            decision="VERIFIED",
            key=f"complex-identity-{uuid4().hex}",
        )
    assert review_command.drain_one_margin_review_command("correction-worker")

    with postgres_get_conn() as conn:
        linked = conn.execute(
            "SELECT complex_id FROM real_estate_transactions WHERE id=%s",
            (transaction_id,),
        ).fetchone()
        assert str(linked["complex_id"]) == str(complex_id)
        # 승인 이후의 head를 근거로 철회 커맨드를 낸다.
        revoke_id = _issue(
            conn,
            complex_id,
            _head_revision_id(conn, complex_id),
            decision="UNVERIFIED",
            key=f"complex-identity-{uuid4().hex}",
        )

    assert review_command.drain_one_margin_review_command("correction-worker")

    with postgres_get_conn() as conn:
        command = conn.execute(
            "SELECT status, result_json FROM margin_review_command WHERE id=%s",
            (revoke_id,),
        ).fetchone()
        transaction = conn.execute(
            "SELECT complex_id, identity_status FROM real_estate_transactions WHERE id=%s",
            (transaction_id,),
        ).fetchone()
        head_status = conn.execute(
            "SELECT identity_status FROM housing_complex_revision WHERE id=%s",
            (_head_revision_id(conn, complex_id),),
        ).fetchone()["identity_status"]
        revision = conn.execute(
            """
            SELECT complex_id, identity_status FROM transaction_revision
            WHERE transaction_id=%s ORDER BY revision_no DESC LIMIT 1
            """,
            (transaction_id,),
        ).fetchone()

    assert command["status"] == "DONE"
    assert command["result_json"]["previousDecision"] == "VERIFIED"
    assert command["result_json"]["unlinkedTransactionCount"] == 1
    assert head_status == "UNVERIFIED"
    assert transaction["complex_id"] is None
    assert transaction["identity_status"] == "UNVERIFIED"
    # 해제도 revision으로 남는다(삭제하지 않는다).
    assert revision["complex_id"] is None
    assert revision["identity_status"] == "UNVERIFIED"


def test_same_decision_is_rejected_as_noop(monkeypatch, postgres_get_conn):
    monkeypatch.setattr(review_command, "get_conn", postgres_get_conn)
    with postgres_get_conn() as conn:
        complex_id, revision_id = _seed_complex(
            conn,
            gu_name="강남구",
            display_name=_unique_name("집별무변경단지"),
            jibun=_unique_jibun(),
        )
        command_id = _issue(
            conn,
            complex_id,
            revision_id,
            decision="UNVERIFIED",
            key=f"complex-identity-{uuid4().hex}",
        )

    assert review_command.drain_one_margin_review_command("correction-worker")

    with postgres_get_conn() as conn:
        command = conn.execute(
            "SELECT status, failure_code FROM margin_review_command WHERE id=%s",
            (command_id,),
        ).fetchone()

    assert command["status"] == "FAILED"
    assert command["failure_code"] == "COMPLEX_DECISION_UNCHANGED"


def test_drain_consumes_whole_queue_in_one_tick(monkeypatch, postgres_get_conn):
    """운영자가 여러 건을 승인하면 한 tick에 모두 소비돼야 한다(건당 30초 대기 금지)."""
    monkeypatch.setattr(review_command, "get_conn", postgres_get_conn)
    pending = []
    with postgres_get_conn() as conn:
        # 큐에 이미 남은 다른 커맨드가 있으면 건수 비교가 흔들리므로 기준을 잡는다.
        before = conn.execute(
            "SELECT count(*) AS count FROM margin_review_command WHERE status='PENDING'"
        ).fetchone()["count"]
        for _ in range(3):
            complex_id, revision_id = _seed_complex(
                conn,
                gu_name="강남구",
                display_name=_unique_name("집별큐단지"),
                jibun=_unique_jibun(),
            )
            pending.append(
                _issue(
                    conn,
                    complex_id,
                    revision_id,
                    decision="VERIFIED",
                    key=f"complex-identity-{uuid4().hex}",
                )
            )

    applied = review_command.drain_margin_review_commands("queue-test-worker")

    with postgres_get_conn() as conn:
        statuses = [
            row["status"]
            for row in conn.execute(
                "SELECT status FROM margin_review_command WHERE id = ANY(%s)",
                (pending,),
            ).fetchall()
        ]

    assert applied >= before + 3
    assert statuses == ["DONE", "DONE", "DONE"]


def test_drain_respects_batch_limit(monkeypatch, postgres_get_conn):
    monkeypatch.setattr(review_command, "get_conn", postgres_get_conn)
    with postgres_get_conn() as conn:
        for _ in range(2):
            complex_id, revision_id = _seed_complex(
                conn,
                gu_name="강남구",
                display_name=_unique_name("집별상한단지"),
                jibun=_unique_jibun(),
            )
            _issue(
                conn,
                complex_id,
                revision_id,
                decision="VERIFIED",
                key=f"complex-identity-{uuid4().hex}",
            )

    assert review_command.drain_margin_review_commands("limit-test-worker", limit=1) == 1
    # 상한 때문에 남은 커맨드는 다음 테스트의 큐를 오염시키므로 여기서 비운다.
    review_command.drain_margin_review_commands("limit-test-worker")


def test_stale_expected_revision_leaves_identity_unverified(
    monkeypatch, postgres_get_conn
):
    monkeypatch.setattr(review_command, "get_conn", postgres_get_conn)
    name = _unique_name("집별경합단지")
    with postgres_get_conn() as conn:
        complex_id, _ = _seed_complex(
            conn, gu_name="강남구", display_name=name, jibun=_unique_jibun()
        )
        command_id = _issue(
            conn,
            complex_id,
            999_999_999,
            decision="VERIFIED",
            key=f"complex-identity-{uuid4().hex}",
        )

    assert review_command.drain_one_margin_review_command("complex-identity-worker")

    with postgres_get_conn() as conn:
        command = conn.execute(
            "SELECT status, failure_code FROM margin_review_command WHERE id=%s",
            (command_id,),
        ).fetchone()
        statuses = [
            row["identity_status"]
            for row in conn.execute(
                "SELECT identity_status FROM housing_complex_revision WHERE complex_id=%s",
                (complex_id,),
            ).fetchall()
        ]

    assert command["status"] == "FAILED"
    assert command["failure_code"] == "STALE_EXPECTED_REVISION"
    assert statuses == ["UNVERIFIED"]
