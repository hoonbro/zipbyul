# PR9 계약·최종 회귀 운영

## 자동 검증

```bash
collector/.venv/bin/python -m pytest -q contracts/tests
cd collector && .venv/bin/ruff check . && .venv/bin/pytest -q
cd ../api && ./gradlew test --no-daemon
cd ../web && pnpm lint && pnpm test && pnpm build
bash ../scripts/data_quality_check.sh
```

계약 검증은 OpenAPI 3.1 구조 유효성, Spring controller의 path·method·query/path parameter·request body·security·성공 응답, `enums.yaml`과 Python·Java·TypeScript binding의 동등성을 검사한다. `APPLICATION` 일정 타입의 domain event 혼용과 legacy notification 상태의 inbox/delivery schema 재사용도 차단한다.

장애 회귀는 API 통합 테스트에서 만료 lease 회수, 다중 worker 중복 claim 방지, 이전 claim token fencing, provider 일시 실패·설정 실패·영구 기기 실패를 검증한다. Collector 테스트는 page/지역/상세 endpoint 부분 실패와 기존 데이터 보존을 검증한다.

## Compose smoke

실제 공공 API 호출을 피하기 위해 smoke에서는 Collector를 기동하지 않는다. `.env`를 준비한 뒤 다음 명령으로 PostgreSQL 16, Flyway, API, Web 핵심 경로와 `/internal/*` fail-closed를 검증한다.

```bash
bash scripts/compose_smoke.sh
```

스크립트는 종료 시 컨테이너와 smoke volume을 제거한다. 실제 수집 E2E는 승인된 fixture/mock endpoint가 준비된 환경에서 별도로 실행한다.

실제 데이터가 있는 베타/운영 점검에서는 최신성 경고까지 실패시키는 strict 게이트를 추가한다.

```bash
bash scripts/data_quality_check.sh --strict
```

## 로컬 성능 회귀

운영 snapshot과 같은 데이터에서 다음을 실행한다.

```bash
psql "$DATABASE_URL" -f db/diagnostics/senior_review_benchmark.sql
```

warm-cache 단일 연결 기준으로 V2 inbox p95 150ms, `housing_complex` 검색 p95 20ms를 넘으면 스크립트가 실패한다. 이는 운영 동시성 SLO가 아니며, 알림 fan-out 처리량은 provider mock과 운영 규모 fixture에서 별도 기록한다.

운영 snapshot 없이 인덱스 규모 회귀만 확인하려면 격리된 임시 PostgreSQL에 inbox 10만 건과 단지 100만 건을 만드는 다음 명령을 사용한다.

```bash
bash scripts/performance_regression.sh
```

2026-07-14 로컬 synthetic 실행에서는 inbox 10만 건 p95 0.020ms, 단지 100만 건 p95 5.107ms였다. 단일 연결 warm-cache 측정이므로 운영 동시성 SLO로 사용하지 않는다.
