# 안전마진 Phase 1 live gate 운영 절차

## 목적과 범위

이 절차는 Phase 1 R-ONE, 단지 identity, 도로명주소 좌표 보강을 검증한다.

- R-ONE 월별 지수의 최근 48개월 수집 범위와 멱등성을 확인한다.
- REB 단지 원천의 canonical/revision 적재와 충돌 목록을 확인한다.
- 도로명주소 검색 결과를 REB PNU와 일치시킨 후 UTM-K 좌표를 WGS84로 변환한다.
- 좌표 결과가 있는 실제 cardinality에서 공간 인덱스 실행계획을 확인한다.
- `evaluation_eligible`은 `false`로 유지하며 Phase 2 평가를 열지 않는다.
- API 키, 전체 요청 URL, 서비스 키는 출력하거나 로그에 남기지 않는다.

## 실행

좌표 수집에는 서로 다른 두 API 승인키가 필요하다.

```dotenv
JUSO_SEARCH_API_KEY=검색_API_승인키
JUSO_COORD_API_KEY=좌표제공_API_승인키
JUSO_COORD_BATCH_SIZE=1000
```

좌표제공 API는 5초에 10건 제한이 있다. Collector는 0.55초 간격으로 좌표 요청을 직렬 실행하고, 기본 1,000건씩 매일 05:30에 처리한다.

```bash
docker compose exec -T collector python collect.py --source juso_coordinate
```

매칭은 주소 검색 결과의 `bdMgtSn` 앞 19자리와 REB PNU가 유일하게 일치할 때만 성공한다. `NO_MATCH`/`AMBIGUOUS`는 30일 후, 일시 실패는 1일 후 재시도한다. 원천 단지 revision이 바뀌면 재시도 시점 전이어도 다시 검증한다.

R-ONE 수집기를 실행한 뒤 동일한 명령을 한 번 더 실행해 멱등성을 확인한다.

```bash
docker compose exec -T collector python collect.py --source rone
docker compose exec -T collector python collect.py --source rone
```

읽기 전용 live gate를 실행한다.

```bash
scripts/margin_phase1_live_gate.sh --strict-rone
```

`--strict-rone`은 다음 조건이 충족되지 않으면 실패한다.

- 최근 R-ONE job이 `SUCCESS`
- 요청 월 48개가 모두 성공
- 서울 25개 자치구가 모두 존재
- 완전한 월이 36개 이상이며 불완전 월이 없음
- 수집 결과의 `evaluation_eligible=false`

두 번째 R-ONE 실행에서는 `new=0`, `revision=0`이어야 한다.

## 2026-07-20~21 기준 관측 결과

- R-ONE 원천 11,013건 중 서울 25개 자치구 × 48개월인 1,200건을 적재했다.
- 대상 기간은 2022-07부터 2026-06까지이며, 48개월 모두 완전했다.
- 원천의 월 식별자는 연도가 아니라 `YYYYMM` 형식이어야 한다.
- R-ONE 값은 소수점 6자리로 보존한다. 정밀도 migration 적용 후 즉시 재실행 결과는 `revision=0`이다.
- REB canonical 단지 9,458건은 법정동, 주소, 승인일, 세대수 속성을 보유한다.
- 2026-07-21 좌표 adapter·EPSG:5179→4326 변환·PNU 유일 매칭·재시도 상태를 V43과 fixture로 고정했다.
- 2026-07-21~22 별도 검색 API 승인키를 적용한 1,100건 SHADOW 수집은 842건 매칭, 198건 PNU 불일치, 60건 다중 후보, API 실패 0건이었다. 누적 좌표 coverage는 9,458건 중 842건(8.90%)이며 모두 서울 범위 안이다.
- 실제 좌표 842건에서 강남역 중심 2km `ST_DWithin` 쿼리는 geography GIST 인덱스를 사용했고 2026-07-22 로컬 측정 실행시간은 5.495ms였다. 절대 query budget 승인 전이므로 참고 측정값으로만 사용한다.
- 좌표 revision이 생겨도 canonical과 crosswalk은 자동으로 `VERIFIED`되지 않는다.
- 충돌 분류는 `LINKED` 5,995건, `LEGACY_ALREADY_LINKED` 1,617건이며 현재 `UNVERIFIED` crosswalk은 8건이다.

## 결과 해석과 남은 gate

R-ONE 응답에는 `publishedAt`이나 기준시점 변경(rebase) 메타데이터가 없다. 현재 48개월은 **기준월(reference month) 범위**이며, 각 값이 과거에 언제 알려졌는지를 나타내는 48개월 `knownAt` archive가 아니다. 현재 적재분은 모두 최초 관측일인 2026-07-20을 `knownAt`으로 가지므로 historical vintage gate와 Phase 3 재현성 조건을 충족하지 않는다.

공간 GIST 인덱스가 쿼리 계획에 사용되는 것은 확인했지만, 실제 좌표 cardinality 기준 성능 검증은 검색 API 승인키 적용·backfill 후 다시 수행해야 한다.

충돌 진단은 검토 대상을 추출할 뿐 자동 병합하거나 `VERIFIED`로 승격하지 않는다. `margin_phase1_live_gate.sql`의 상위 50개 목록에서 원천 키, 원천명, 주소, 기존 연결 UUID와 후보 UUID를 비교해 수동 검토한다.

좌표 기반 근접 매칭, 운영 성능 gate, 수동 검증 완료 및 historical vintage 확보 전에는 Phase 2 평가를 활성화하지 않는다.
