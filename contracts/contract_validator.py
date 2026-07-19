"""집별 OpenAPI·Spring route·stack enum 드리프트 검증기."""

from __future__ import annotations

import re
import runpy
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import yaml
from openapi_spec_validator import validate

try:
    from contracts.ownership_validator import validate_ownership
except ModuleNotFoundError:  # 직접 실행: python contracts/contract_validator.py
    from ownership_validator import validate_ownership

HTTP_METHODS = {"get", "post", "put", "patch", "delete"}
MAPPING_METHOD = {
    "Get": "get",
    "Post": "post",
    "Put": "put",
    "Patch": "patch",
    "Delete": "delete",
}


@dataclass(frozen=True)
class Parameter:
    name: str
    location: str
    required: bool


@dataclass(frozen=True)
class Route:
    method: str
    path: str
    parameters: tuple[Parameter, ...]
    request_body: bool
    anonymous_security: bool
    success_status: str
    returns_content: bool
    return_type: str
    source: str


def load_yaml(path: Path) -> dict[str, Any]:
    with path.open(encoding="utf-8") as stream:
        loaded = yaml.safe_load(stream)
    if not isinstance(loaded, dict):
        raise ValueError(f"YAML root must be an object: {path}")
    return loaded


def enum_codes(enums: dict[str, Any], key: str) -> set[str]:
    values = enums[key]
    if not isinstance(values, list):
        raise ValueError(f"{key} must be a list")
    return {
        str(value["code"] if isinstance(value, dict) else value)
        for value in values
    }


def _annotation_argument(args: str, fallback: str) -> str:
    named = re.search(r"\b(?:name|value)\b\s*=\s*\"([^\"]+)\"", args)
    if named:
        return named.group(1)
    positional = re.match(r'\s*\"([^\"]+)\"', args)
    return positional.group(1) if positional else fallback


def _split_parameters(raw: str) -> list[str]:
    parts: list[str] = []
    start = 0
    paren_depth = 0
    angle_depth = 0
    for index, char in enumerate(raw):
        if char == "(":
            paren_depth += 1
        elif char == ")":
            paren_depth -= 1
        elif char == "<":
            angle_depth += 1
        elif char == ">":
            angle_depth -= 1
        elif char == "," and paren_depth == 0 and angle_depth == 0:
            parts.append(raw[start:index].strip())
            start = index + 1
    tail = raw[start:].strip()
    if tail:
        parts.append(tail)
    return parts


def _parse_parameters(raw: str) -> tuple[tuple[Parameter, ...], bool, bool]:
    parameters: list[Parameter] = []
    request_body = False
    anonymous_security = False
    for part in _split_parameters(raw):
        variable_match = re.search(r"([A-Za-z_][A-Za-z0-9_]*)\s*$", part)
        if variable_match is None:
            continue
        variable = variable_match.group(1)
        body = re.search(r"@RequestBody(?:\(([^)]*)\))?", part)
        if body:
            request_body = True
            continue
        for annotation, location in (("RequestParam", "query"), ("PathVariable", "path"), ("RequestHeader", "header")):
            match = re.search(rf"@{annotation}(?:\(([^)]*)\))?", part)
            if match is None:
                continue
            args = match.group(1) or ""
            name = _annotation_argument(args, variable)
            required = location == "path" or (
                "required = false" not in args and "defaultValue" not in args
            )
            if location == "header" and name == "X-Anonymous-Id":
                anonymous_security = required
            else:
                parameters.append(Parameter(name, location, required))
            break
    return tuple(parameters), request_body, anonymous_security


def _join_path(base: str, child: str) -> str:
    path = "/".join(part.strip("/") for part in (base, child) if part.strip("/"))
    return "/" + path


def parse_controller_routes(api_source: Path) -> list[Route]:
    routes: list[Route] = []
    mapping_pattern = re.compile(
        r"@(Get|Post|Put|Patch|Delete)Mapping(?:\(\s*\"([^\"]*)\"\s*\))?"
    )
    signature_pattern = re.compile(
        r"(?P<annotations>(?:\s*@[A-Za-z0-9_.]+(?:\([^)]*\))?)*)\s*"
        r"public\s+(?P<return>[A-Za-z0-9_.,<>? ]+?)\s+[A-Za-z0-9_]+\s*"
        r"\((?P<params>.*?)\)\s*(?:throws\s+[^{]+)?\{",
        re.DOTALL,
    )
    for path in sorted(api_source.rglob("*Controller.java")):
        source = path.read_text(encoding="utf-8")
        class_mapping = re.search(r'@RequestMapping\(\s*\"([^\"]+)\"\s*\)', source)
        if class_mapping is None:
            continue
        base = class_mapping.group(1)
        matches = list(mapping_pattern.finditer(source))
        for index, mapping in enumerate(matches):
            end = matches[index + 1].start() if index + 1 < len(matches) else len(source)
            segment = source[mapping.end():end]
            signature = signature_pattern.search(segment)
            if signature is None:
                raise ValueError(f"Spring method signature parse failed: {path}:{mapping.start()}")
            parameters, request_body, anonymous_security = _parse_parameters(signature.group("params"))
            annotations = signature.group("annotations")
            if "HttpStatus.NO_CONTENT" in annotations:
                success_status = "204"
            elif "ResponseEntity.status(HttpStatus.CREATED)" in segment:
                success_status = "201"
            else:
                success_status = "200"
            method = MAPPING_METHOD[mapping.group(1)]
            child = mapping.group(2) or ""
            routes.append(Route(
                method=method,
                path=_join_path(base, child),
                parameters=parameters,
                request_body=request_body,
                anonymous_security=anonymous_security,
                success_status=success_status,
                returns_content=signature.group("return").strip() != "void",
                return_type=signature.group("return").strip(),
                source=str(path),
            ))
    return routes


def _security_names(operation: dict[str, Any]) -> set[str]:
    return {
        name
        for requirement in operation.get("security", [])
        for name in requirement
    }


RESPONSE_SCHEMA_ALIASES = {
    "AnnouncementListResponse": "AnnouncementList",
    "CalendarItemDto": "CalendarItem",
    "FeedHomeResponse": "FeedHome",
    "HousePriceOutlookResponse": "HousePriceOutlook",
    "ManualAnnouncementQueueItem": "ManualAnnouncementQueueItem",
    "PreferencesResponse": "Preferences",
    "QueueItem": "ManualAnnouncementQueueItem",
    "RecentTransactionsResponse": "RecentTransactions",
    "ReplayResult": "NotificationReplayResult",
    "SelfIndexResponse": "SelfIndex",
}


def _expected_response_schema(java_type: str) -> tuple[str, bool] | None:
    value = java_type.replace("?", "").strip()
    if value.startswith("ResponseEntity<"):
        value = value[len("ResponseEntity<"):-1]
    is_array = value.startswith("List<")
    if is_array:
        value = value[len("List<"):-1]
    base = value.split(".")[-1].strip()
    if base in {"Map", "Object", "String", "void"} or value.startswith("Map<"):
        return None
    return RESPONSE_SCHEMA_ALIASES.get(base, base), is_array


def _documented_response_schema(response: dict[str, Any]) -> tuple[str | None, bool] | None:
    schema = response.get("content", {}).get("application/json", {}).get("schema")
    if not isinstance(schema, dict):
        return None
    is_array = schema.get("type") == "array"
    target = schema.get("items", {}) if is_array else schema
    reference = target.get("$ref") if isinstance(target, dict) else None
    return (reference.rsplit("/", 1)[-1] if reference else None, is_array)


def compare_routes(openapi: dict[str, Any], routes: list[Route]) -> list[str]:
    errors: list[str] = []
    paths = openapi.get("paths", {})
    actual_keys = {(route.path, route.method) for route in routes}
    documented_keys = {
        (path, method)
        for path, item in paths.items()
        for method in item
        if method in HTTP_METHODS
    }
    for key in sorted(actual_keys - documented_keys):
        errors.append(f"controller operation missing from OpenAPI: {key[1].upper()} {key[0]}")
    for key in sorted(documented_keys - actual_keys):
        errors.append(f"OpenAPI operation missing from controller: {key[1].upper()} {key[0]}")

    for route in routes:
        operation = paths.get(route.path, {}).get(route.method)
        if operation is None:
            continue
        documented_parameters = {
            (parameter["name"], parameter["in"]): bool(parameter.get("required", False))
            for parameter in operation.get("parameters", [])
            if "$ref" not in parameter
        }
        actual_parameters = {
            (parameter.name, parameter.location): parameter.required
            for parameter in route.parameters
        }
        if actual_parameters != documented_parameters:
            errors.append(
                f"parameter drift {route.method.upper()} {route.path}: "
                f"controller={actual_parameters} openapi={documented_parameters}"
            )
        documented_body = "requestBody" in operation
        if route.request_body != documented_body:
            errors.append(
                f"request body drift {route.method.upper()} {route.path}: "
                f"controller={route.request_body} openapi={documented_body}"
            )
        if route.request_body and not operation["requestBody"].get("required", False):
            errors.append(f"request body must be required: {route.method.upper()} {route.path}")

        security = _security_names(operation)
        if route.path.startswith("/internal/"):
            if security != {"internalToken"}:
                errors.append(f"internalToken security drift: {route.method.upper()} {route.path}")
            if "403" not in operation.get("responses", {}):
                errors.append(f"internal operation lacks 403 response: {route.method.upper()} {route.path}")
        elif "internalToken" in security:
            errors.append(f"public operation uses internalToken: {route.method.upper()} {route.path}")
        if route.anonymous_security and "anonymousId" not in security:
            errors.append(f"anonymousId security missing: {route.method.upper()} {route.path}")

        response = operation.get("responses", {}).get(route.success_status)
        if response is None:
            errors.append(
                f"success response drift {route.method.upper()} {route.path}: "
                f"expected {route.success_status}"
            )
        elif route.returns_content and route.success_status != "204" and "content" not in response:
            errors.append(f"response schema missing: {route.method.upper()} {route.path}")
        elif not route.returns_content and "content" in response:
            errors.append(f"void response must not contain content: {route.method.upper()} {route.path}")
        elif response is not None and route.returns_content:
            expected_schema = _expected_response_schema(route.return_type)
            documented_schema = _documented_response_schema(response)
            if expected_schema is not None and expected_schema != documented_schema:
                errors.append(
                    f"response type drift {route.method.upper()} {route.path}: "
                    f"controller={expected_schema} openapi={documented_schema}"
                )
    return errors


def _schema_enum(openapi: dict[str, Any], *path: str) -> set[str]:
    node: Any = openapi
    for part in path:
        node = node[part]
    return {str(value) for value in node["enum"] if value is not None}


def _java_enum(path: Path) -> set[str]:
    source = re.sub(r"/\*.*?\*/|//.*?$", "", path.read_text(encoding="utf-8"), flags=re.DOTALL | re.MULTILINE)
    body = re.search(r"enum\s+\w+\s*\{(.*?)}", source, re.DOTALL)
    if body is None:
        raise ValueError(f"Java enum parse failed: {path}")
    return set(re.findall(r"\b[A-Z][A-Z0-9_]*\b", body.group(1)))


def _ts_array_codes(source: str, constant: str) -> set[str]:
    body = re.search(rf"export const {constant}[^=]*=\s*\[(.*?)]", source, re.DOTALL)
    if body is None:
        raise ValueError(f"TypeScript array parse failed: {constant}")
    return set(re.findall(r"code:\s*'([A-Z0-9_]+)'", body.group(1)))


def _ts_record_keys(source: str, constant: str) -> set[str]:
    body = re.search(rf"export const {constant}[^=]*=\s*\{{(.*?)\n}}", source, re.DOTALL)
    if body is None:
        raise ValueError(f"TypeScript record parse failed: {constant}")
    return set(re.findall(r"^\s*([A-Z][A-Z0-9_]*):", body.group(1), re.MULTILINE))


def _ts_interest_availability(source: str) -> dict[str, bool]:
    body = re.search(r"export const INTEREST_TYPES[^=]*=\s*\[(.*?)]", source, re.DOTALL)
    if body is None:
        raise ValueError("TypeScript array parse failed: INTEREST_TYPES")
    return {
        code: available == "true"
        for code, available in re.findall(
            r"code:\s*'([A-Z0-9_]+)'.*?available:\s*(true|false)", body.group(1)
        )
    }


def compare_enum_bindings(root: Path, enums: dict[str, Any], openapi: dict[str, Any]) -> list[str]:
    errors: list[str] = []

    def compare(name: str, expected: set[str], actual: set[str]) -> None:
        if expected != actual:
            errors.append(
                f"enum drift {name}: missing={sorted(expected - actual)} extra={sorted(actual - expected)}"
            )

    java_bindings = {
        "java.interest_type": ("interest_type", "api/src/main/java/com/jipbyul/api/user/domain/InterestType.java"),
        "java.alert_level": ("alert_level", "api/src/main/java/com/jipbyul/api/user/domain/AlertLevel.java"),
        "java.push_outcome": ("push_outcome", "api/src/main/java/com/jipbyul/api/notification/domain/PushOutcome.java"),
    }
    for name, (key, relative) in java_bindings.items():
        compare(name, enum_codes(enums, key), _java_enum(root / relative))

    ts_source = (root / "web/src/lib/constants.ts").read_text(encoding="utf-8")
    for name, key, reader, constant in (
        ("typescript.interest_type", "interest_type", _ts_array_codes, "INTEREST_TYPES"),
        ("typescript.alert_level", "alert_level", _ts_array_codes, "ALERT_LEVELS"),
        ("typescript.event_type", "event_type", _ts_record_keys, "EVENT_TYPE_LABELS"),
        ("typescript.supply_type", "supply_type", _ts_record_keys, "SUPPLY_TYPE_LABELS"),
        ("typescript.trade_type", "trade_type", _ts_record_keys, "TRADE_TYPE_LABELS"),
    ):
        compare(name, enum_codes(enums, key), reader(ts_source, constant))
    expected_availability = {
        value["code"]: bool(value.get("mvp", True))
        for value in enums["interest_type"]
    }
    if expected_availability != _ts_interest_availability(ts_source):
        errors.append("enum metadata drift typescript.interest_type.available")

    python_bindings = runpy.run_path(str(root / "collector/src/jipbyul_collector/contract_enums.py"))
    for name, key, constant in (
        ("python.event_type", "event_type", "EVENT_TYPES"),
        ("python.announcement_schedule_type", "announcement_schedule_type", "ANNOUNCEMENT_SCHEDULE_TYPES"),
        ("python.supply_type", "supply_type", "SUPPLY_TYPES"),
        ("python.trade_type", "trade_type", "TRADE_TYPES"),
        ("python.collection_status", "collection_status", "COLLECTION_STATUSES"),
        ("python.presentation_type", "presentation_type", "PRESENTATION_TYPES"),
        ("python.recruitment_type", "recruitment_type", "RECRUITMENT_TYPES"),
    ):
        compare(name, enum_codes(enums, key), set(python_bindings[constant]))

    openapi_bindings = {
        "openapi.anonymous_user_status": (
            "anonymous_user_status", ("components", "schemas", "AnonymousUserResponse", "properties", "status")
        ),
        "openapi.alert_level": (
            "alert_level", ("components", "schemas", "PreferencesRequest", "properties", "alertLevel")
        ),
        "openapi.interest_type": (
            "interest_type", ("components", "schemas", "PreferencesRequest", "properties", "interestTypes", "items")
        ),
        "openapi.preferences_response_alert_level": (
            "alert_level", ("components", "schemas", "Preferences", "properties", "alertLevel")
        ),
        "openapi.preferences_response_interest_type": (
            "interest_type", ("components", "schemas", "Preferences", "properties", "interestTypes", "items")
        ),
        "openapi.trade_type": (
            "trade_type", ("components", "schemas", "RecentTransactionItem", "properties", "tradeType")
        ),
        "openapi.announcement_schedule_type": (
            "announcement_schedule_type", ("components", "schemas", "AnnouncementSchedule", "properties", "scheduleType")
        ),
        "openapi.event_type": (
            "event_type", ("components", "schemas", "CalendarItem", "properties", "eventType")
        ),
        "openapi.supply_type": (
            "supply_type", ("components", "schemas", "AnnouncementSummary", "properties", "supplyType")
        ),
        "openapi.presentation_type": (
            "presentation_type", ("components", "schemas", "AnnouncementSummary", "properties", "presentationType")
        ),
        "openapi.recruitment_type": (
            "recruitment_type", ("components", "schemas", "AnnouncementSummary", "properties", "recruitmentType")
        ),
        "openapi.notification_status": (
            "notification_status", ("components", "schemas", "NotificationLogItem", "properties", "status")
        ),
        "openapi.notification_channel": (
            "notification_channel", ("components", "schemas", "NotificationLogItem", "properties", "channel")
        ),
        "openapi.notification_inbox_state": (
            "notification_inbox_state", ("components", "schemas", "NotificationLogItem", "properties", "readState")
        ),
        "openapi.collection_status": (
            "collection_status", ("components", "schemas", "CollectJobLog", "properties", "status")
        ),
    }
    for name, (key, pointer) in openapi_bindings.items():
        compare(name, enum_codes(enums, key), _schema_enum(openapi, *pointer))

    event_types = enum_codes(enums, "event_type")
    schedule_types = enum_codes(enums, "announcement_schedule_type")
    if "APPLICATION" in event_types:
        errors.append("announcement schedule APPLICATION must not be a domain event_type")
    if "APPLICATION" not in schedule_types:
        errors.append("announcement schedule APPLICATION is missing")
    if enum_codes(enums, "notification_status") == enum_codes(enums, "notification_inbox_state"):
        errors.append("legacy notification_status must remain separate from inbox state")
    migration = (root / "db/migration/V30__notification_v2_foundation.sql").read_text(encoding="utf-8")
    inbox = re.search(r"CREATE TABLE notification_inbox \((.*?)\n\);", migration, re.DOTALL)
    delivery = re.search(r"CREATE TABLE notification_delivery \((.*?)\n\);", migration, re.DOTALL)
    if inbox is None or "state varchar(10) NOT NULL DEFAULT 'UNREAD'" not in inbox.group(1):
        errors.append("notification_inbox must use its own UNREAD/READ state")
    if delivery is None or "status varchar(16) NOT NULL DEFAULT 'PENDING'" not in delivery.group(1):
        errors.append("notification_delivery must use its own delivery status")
    legacy_only = enum_codes(enums, "notification_status") - enum_codes(
        enums, "notification_delivery_status"
    )
    if delivery and any(f"'{status}'" in delivery.group(1) for status in legacy_only):
        errors.append("legacy notification_status leaked into notification_delivery schema")
    return errors


def validate_repository(root: Path) -> list[str]:
    openapi = load_yaml(root / "contracts/openapi.yaml")
    enums = load_yaml(root / "contracts/enums.yaml")
    validate(openapi)
    errors = compare_routes(openapi, parse_controller_routes(root / "api/src/main/java"))
    errors.extend(compare_enum_bindings(root, enums, openapi))
    errors.extend(validate_ownership(root))
    return errors


def main() -> int:
    root = Path(__file__).resolve().parents[1]
    errors = validate_repository(root)
    if errors:
        print("Contract validation failed:")
        for error in errors:
            print(f"- {error}")
        return 1
    print("Contract validation passed: OpenAPI 3.1, Spring routes, enum bindings")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
