from pathlib import Path

from contracts.ownership_validator import validate_ownership

ROOT = Path(__file__).resolve().parents[2]


def test_runtime_sql_respects_api_collector_writer_boundaries():
    assert validate_ownership(ROOT) == []
