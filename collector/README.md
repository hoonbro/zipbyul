# collector — 수집·정규화·분석 (Python)

공식 공공 API를 주기 폴링해 표준 스키마로 정규화하고, 변화를 감지해 `domain_event`(outbox)를 발행한다. **정규화 테이블의 유일한 writer.** Spring은 읽기만 한다.

## 파이프라인 4단계 (모든 Adapter 공통)
1. **fetch** — 원천 응답을 `raw_payload`에 그대로 저장(감사·재처리). 페이지네이션·지수백오프·트래픽 한도(개발계정 1만/일).
2. **normalize** — 지역(`region_code`)·날짜·공급유형·출처·원문링크를 표준 스키마로 매핑.
3. **dedup** — 멱등 키 해시 upsert(`dedup_hash` UNIQUE). 실거래 신규는 `first_seen_at`로 감지.
4. **emit** — 신규/변경 시 `domain_event(status=NEW, base_score=...)` 발행.

## 디렉토리
- `adapters/` — 청약홈 · LH · 국토부 실거래 · ECOS(서울 CSI·금리)
- `normalize/` — 표준 스키마 변환, dedup, first_seen_at
- `enrich/` — base_score 산정, domain_event 발행
- `scheduler/` — APScheduler/cron 잡 정의 (소스별 격리)
- `fixtures/` — 0주차 PoC 실응답 저장 → 외부 API 없이 normalize→serving 개발/테스트
- `notebooks/` — 0주차 A등급 5개 API 실호출 검증 노트북

enum/코드는 `../contracts/enums.yaml`(부록 A SSOT)을 따른다.

## 실행 방법 (수동 실행)

현재 디렉토리(`collector/`)에 구성된 파이썬 가상환경을 활성화하여 `collect.py`를 실행할 수 있습니다.

```bash
# 1. 가상환경 활성화 (필수)
source .venv/bin/activate

# 2. 실행 옵션
python collect.py                     # 전체 소스 1회 수집
python collect.py --source applyhome  # 특정 소스만 수집 (applyhome, lh, molit, ecos)
python collect.py --schedule          # 데몬 스케줄러 모드로 실행
python collect.py --margin-shadow     # 완료주택 안전마진 SHADOW batch 1회 실행
```

SHADOW 정기 계산은 `SAFETY_MARGIN_SHADOW_ENABLED=true`일 때만 매일 02:30에
등록된다. 기본값은 비활성이며 결과는 내부 evaluation 테이블에만 기록되고 공개 API와
알림에는 사용되지 않는다. 공고별 트랜잭션을 분리해 한 공고 실패가 다른 publication을
막지 않는다.

## 모집공고 PDF (DATA-02)

청약홈 상세 페이지에서 공식 `static.applyhome.co.kr` 모집공고문 링크를 발견해
`announcement_attachment`에 등록한다. 등록된 HTTPS 첨부는 별도 파이프라인이 제한된
메모리에서만 읽는다. 가격 tier, 잔여 세대수, 필수 유상옵션, 입주예정월을 추출한 뒤
PDF bytes는 즉시 폐기하고 SHA-256·크기·원본 URL·근거 행만 저장한다.
원문이 없으므로 결과는 항상 `UNVERIFIED` 후보이며 비용 상한도 검증 완료로 승격하지
않는다. 첨부 이용조건 승인 전에는 `ANNOUNCEMENT_PDF_ENABLED=false`를 유지한다.

활성화 전 환경변수는 `.env.example`의 `ANNOUNCEMENT_PDF_*`를 참고한다. 수동 실행은
다음과 같다.

```bash
python collect.py --source announcement_pdf
```
