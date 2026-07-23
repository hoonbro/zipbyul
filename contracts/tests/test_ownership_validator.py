from pathlib import Path

from contracts.ownership_validator import (
    API_OWNED,
    COLLECTOR_OWNED,
    SHARED_PROTOCOL,
    validate_ownership,
)

ROOT = Path(__file__).resolve().parents[2]


def test_runtime_sql_respects_api_collector_writer_boundaries():
    assert validate_ownership(ROOT) == []


def test_phase1_shared_protocol_is_not_claimed_by_one_owner():
    assert SHARED_PROTOCOL == {
        "margin_review_command",
        "margin_review_command_approval",
    }
    assert SHARED_PROTOCOL.isdisjoint(COLLECTOR_OWNED)
    assert SHARED_PROTOCOL.isdisjoint(API_OWNED)
    assert "margin_review_command_result" in COLLECTOR_OWNED


def test_phase2_shadow_evaluation_tables_are_collector_owned():
    assert {
        "margin_evaluation_announcement",
        "margin_evaluation_batch",
        "margin_evaluation_comparable",
        "margin_evaluation_publication",
        "margin_evaluation_publication_current",
        "margin_evaluation_snapshot",
        "margin_evaluation_subject",
    } <= COLLECTOR_OWNED
