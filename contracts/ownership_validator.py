"""Runtime SQL의 API/Collector writer 경계를 정적 검증한다."""

from __future__ import annotations

import re
from pathlib import Path

DML_PATTERN = re.compile(
    r"\b(?:INSERT\s+INTO|UPDATE|DELETE\s+FROM)\s+([a-z_][a-z0-9_]*)",
    re.IGNORECASE,
)

COLLECTOR_OWNED = {
    "announcement_attachment",
    "announcement_eligibility",
    "announcement_offering",
    "announcement_region",
    "announcement_schedule",
    "announcement_site",
    "announcement_unit",
    "collect_job_log",
    "housing_announcements",
    "housing_complex",
    "market_index_snapshots",
    "market_index_values",
    "raw_payload",
    "real_estate_transactions",
    "source_health_status",
    "source_registry",
    "transaction_source_snapshot",
}

API_OWNED = {
    "anonymous_users",
    "notification_delivery",
    "notification_digest_cursor",
    "notification_digest_run",
    "notification_fanout_sequence",
    "notification_inbox",
    "notification_logs",
    "notification_replay_audit",
    "user_devices",
    "user_preferences",
    "user_watch_complexes",
    "user_watch_regions",
}


def written_tables(paths: list[Path]) -> dict[str, set[Path]]:
    writes: dict[str, set[Path]] = {}
    for path in paths:
        source = path.read_text(encoding="utf-8")
        for table in DML_PATTERN.findall(source):
            writes.setdefault(table.lower(), set()).add(path)
    return writes


def validate_ownership(root: Path) -> list[str]:
    api_paths = sorted((root / "api/src/main/java").rglob("*.java"))
    collector_paths = sorted((root / "collector/src").rglob("*.py"))
    collector_paths.append(root / "collector/collect.py")

    api_writes = written_tables(api_paths)
    collector_writes = written_tables(collector_paths)
    errors: list[str] = []

    for table in sorted(COLLECTOR_OWNED & api_writes.keys()):
        files = ", ".join(str(path.relative_to(root)) for path in api_writes[table])
        errors.append(f"API writes collector-owned table {table}: {files}")
    for table in sorted(API_OWNED & collector_writes.keys()):
        files = ", ".join(
            str(path.relative_to(root)) for path in collector_writes[table]
        )
        errors.append(f"Collector writes API-owned table {table}: {files}")

    policy_store = (
        root
        / "api/src/main/java/com/jipbyul/api/admin/adapter/out/jdbc/JdbcPolicyEventStore.java"
    ).read_text(encoding="utf-8")
    if "policy_events.source_code='ADMIN_MANUAL'" not in policy_store:
        errors.append("manual policy upsert must fail closed on non-ADMIN_MANUAL conflicts")
    if "WHERE ref_type='POLICY' AND ref_id=:id" not in policy_store:
        errors.append("API calendar writes must remain scoped to ref_type=POLICY")

    collector_calendar = (
        root / "collector/src/jipbyul_collector/normalize/calendar.py"
    ).read_text(encoding="utf-8")
    if "ref_type = 'ANNOUNCEMENT'" not in collector_calendar:
        errors.append("Collector calendar writes must remain scoped to ANNOUNCEMENT")

    return errors
