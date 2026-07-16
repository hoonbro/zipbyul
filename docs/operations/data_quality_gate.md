# 데이터 품질 게이트

실제 공공 API를 다시 호출하지 않고 현재 PostgreSQL 데이터의 수집 상태와 핵심 정합성을 점검한다.

```bash
# 구조적 정합성 오류만 실패
bash scripts/data_quality_check.sh

# 최신성·운영 backlog 경고도 실패
bash scripts/data_quality_check.sh --strict

# 운영 snapshot 또는 별도 DB
DATABASE_URL='postgresql://...' bash scripts/data_quality_check.sh --strict
```

기본 모드는 수집 결과 count·상태 불일치, source health 표시 규칙, 캘린더·실거래 이벤트 orphan,
실거래 취소 상태, V2 delivery 상태기계 불일치를 `ERROR`로 판정한다.

`--strict`는 다음 `WARN`도 실패로 처리한다.

- API 소스 health 미기록 또는 주기 초과(ECOS 30시간, 하루 2회 소스 15시간)
- 최근 수집 `PARTIAL`/`FAILED`, 화면 표시 중단
- 공고 접수 시작일·종료일 역전
- 10분 이상 지연된 domain event 또는 V2 delivery
- 최근 10분 기기당 push 3건 초과

Collector를 실행하지 않는 빈 smoke DB에서는 API source health 경고가 정상이다. CI의 migration·구조 검증은
기본 모드를 사용하고, 실제 데이터가 있는 베타/운영 점검에서 `--strict`를 사용한다.
