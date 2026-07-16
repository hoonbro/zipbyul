from copy import deepcopy
from pathlib import Path

from contracts.contract_validator import (
    compare_enum_bindings,
    compare_routes,
    load_yaml,
    parse_controller_routes,
    validate_repository,
)

ROOT = Path(__file__).resolve().parents[2]


def test_repository_contracts_are_structurally_valid_and_in_sync():
    assert validate_repository(ROOT) == []


def test_route_comparison_detects_an_intentional_parameter_drift():
    openapi = load_yaml(ROOT / "contracts/openapi.yaml")
    broken = deepcopy(openapi)
    broken["paths"]["/v1/complexes"]["get"]["parameters"] = []

    errors = compare_routes(broken, parse_controller_routes(ROOT / "api/src/main/java"))

    assert any("parameter drift GET /v1/complexes" in error for error in errors)


def test_route_comparison_detects_response_and_security_drift():
    openapi = load_yaml(ROOT / "contracts/openapi.yaml")
    broken = deepcopy(openapi)
    broken["paths"]["/v1/preferences"]["get"]["responses"]["200"]["content"][
        "application/json"
    ]["schema"]["$ref"] = "#/components/schemas/ErrorResponse"
    broken["paths"]["/internal/source-health"]["get"]["security"] = []

    errors = compare_routes(broken, parse_controller_routes(ROOT / "api/src/main/java"))

    assert any("response type drift GET /v1/preferences" in error for error in errors)
    assert any("internalToken security drift: GET /internal/source-health" in error for error in errors)


def test_enum_comparison_detects_an_intentional_ssot_drift():
    openapi = load_yaml(ROOT / "contracts/openapi.yaml")
    enums = load_yaml(ROOT / "contracts/enums.yaml")
    broken = deepcopy(enums)
    broken["alert_level"].append({"code": "TEST_ONLY", "label": "test"})

    errors = compare_enum_bindings(ROOT, broken, openapi)

    assert any("enum drift java.alert_level" in error for error in errors)
