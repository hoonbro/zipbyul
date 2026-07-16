# 시니어 리뷰 개선 작업 운영 기준선

`집별_시니어리뷰_개선계획_v1.md` 단계 0에서 사용하는 재현 가능한 측정 절차다. 쿼리는 읽기 전용 트랜잭션에서 실행하며 실제 공공 API를 호출하지 않는다.

## 측정 방법

1. PostgreSQL 16 read replica 또는 운영 snapshot 복원 DB를 준비한다.
2. DB 세션 timezone이 `Asia/Seoul`인지 확인한다.
3. 대표 검색 자치구와 검색어를 필요하면 SQL 상단에서 바꾼다.
4. 다음 명령의 출력을 접근 제한된 운영 문서에 보관한다. 접속 문자열과 결과 원문은 저장소에 커밋하지 않는다.

```bash
psql "$DATABASE_URL" -X -f db/diagnostics/senior_review_baseline.sql
psql "$DATABASE_URL" -X -f db/diagnostics/senior_review_benchmark.sql
```

측정 기록에는 다음을 함께 남긴다.

- 측정 시각과 대상 환경
- CPU, 메모리, PostgreSQL 설정과 데이터 디스크 종류
- 테이블별 행 수와 크기
- `domain_event`, `notification_logs`, source별 상태 분포
- 대표 단지 검색의 실행계획, 실행시간, buffer hit/read
- 검색 부하 테스트의 동시성, warm-up, 측정 시간, p50/p95/p99

## 성능 예산 확정 규칙

첫 기준선 측정에서 사용자 API의 p95와 알림 fan-out 처리량을 기록한 뒤 베타 트래픽 가정을 반영해 숫자 예산을 확정한다. 측정하지 않은 값을 임의로 기준선으로 기록하지 않는다. 이후 PR은 같은 데이터 snapshot, 검색어, 동시성, 측정 시간으로 비교한다.

현재 저장소만으로 확인할 수 없는 운영 데이터 규모와 실행 장비 수치는 미기록 상태다. PR 1 완료 전 운영 snapshot에서 위 절차를 한 번 실행해 이 문서가 아닌 접근 제한된 운영 기록에 수치를 채워야 한다.

## 로컬 참고 기준선 — 2026-07-14

이 수치는 운영 성능 예산이 아니라 현재 개발 Compose DB의 비교 출발점이다.

- 환경: Apple M4, host memory 16 GiB, Docker 10 CPU / 약 7.8 GiB, PostgreSQL 16.14
- DB 전체 크기: 약 2,543 MiB, Flyway V29
- 데이터: `real_estate_transactions` 약 134만 행, `notification_logs` 약 202만 행, `domain_event` 약 21만 행
- 크기: 실거래 테이블+인덱스 약 742 MiB, 알림 로그 테이블+인덱스 약 1,017 MiB
- 상태: `domain_event FAILED` 4,309건은 모두 `TRANSACTION_NEW`이며 최대 retry 5회다. `NEW` 155건은 모두 미래 예약으로 현재 due는 0건이다.
- 알림 backlog: `PENDING` 약 10.5만 건 중 측정 시점 due 약 9.4만 건이다. 모두 legacy `DIGEST`이며 100건/분 처리량이면 drain에 약 15.7시간이 필요하다.
- 대표 검색: 강남구/래미안, 21개 결과, 최초 19.9ms·warm-cache p95 8.9ms, `idx_tx_region_month` bitmap index scan 사용
- 알림함: 최다 보유 사용자 50건 조회의 warm-cache p50 111.2ms, p95 113.7ms
- 로컬 회귀 예산: 단일 연결 warm-cache에서 단지 검색 p95 20ms 이하, legacy 알림함 p95 150ms 이하
- 위 검색 수치는 V34 이전 실거래 직접 집계 경로의 역사적 기준선이다. V34 이후 회귀 스크립트는 `housing_complex` trigram 경로와 V2 `notification_inbox`를 측정하며, 대표 데이터가 없는 smoke DB에서는 해당 측정을 건너뛴다.
- 한계: 로컬 회귀 예산은 운영 동시성 p95가 아니다. Compose PostgreSQL에 CPU·memory 제한이 없고 운영 snapshot 여부가 확인되지 않았다. fan-out 처리량 예산은 V30 상태기계에서 provider 호출을 분리한 뒤 측정한다.

베타 성능 예산은 운영과 같은 장비·snapshot에서 동시성 부하를 측정한 뒤 확정한다. 그 전까지 검색 회귀 비교는 동일한 강남구/래미안 쿼리의 실행시간과 buffer read를 기준으로 한다.
