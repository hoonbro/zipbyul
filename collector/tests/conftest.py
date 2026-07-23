"""테스트용 더미 환경변수 — settings.py가 import 시점에 요구하는 키를 채운다."""
import os
import re
from contextlib import contextmanager
from pathlib import Path

import psycopg
import pytest
from psycopg.rows import dict_row
from testcontainers.postgres import PostgresContainer

os.environ.setdefault("DATA_GO_KR_SERVICE_KEY", "test")
os.environ.setdefault("ECOS_API_KEY", "test")
os.environ.setdefault("POSTGRES_DB", "test")
os.environ.setdefault("POSTGRES_USER", "test")
os.environ.setdefault("POSTGRES_PASSWORD", "test")

import sys

sys.path.insert(0, str(Path(__file__).parents[1] / "src"))


@pytest.fixture(scope="session")
def postgres_dsn():
    """PostgreSQL 16에 V1부터 최신 migration까지 순서대로 적용한다."""
    migrations = Path(__file__).parents[2] / "db" / "migration"

    def version(path: Path) -> int:
        match = re.match(r"V(\d+)__", path.name)
        if match is None:
            raise ValueError(f"잘못된 migration 파일명: {path.name}")
        return int(match.group(1))

    with PostgresContainer(
        "postgis/postgis:16-3.5", driver=None
    ).maybe_emulate_amd64() as postgres:
        dsn = postgres.get_connection_url(driver=None)
        with psycopg.connect(dsn, autocommit=True) as conn:
            for migration in sorted(migrations.glob("V*__*.sql"), key=version):
                conn.execute(migration.read_text(encoding="utf-8"))
        yield dsn


@pytest.fixture
def postgres_get_conn(postgres_dsn):
    """collector의 get_conn과 같은 형태의 임시 PostgreSQL connection factory."""

    @contextmanager
    def get_conn():
        with psycopg.connect(postgres_dsn, row_factory=dict_row) as conn:
            yield conn

    return get_conn
