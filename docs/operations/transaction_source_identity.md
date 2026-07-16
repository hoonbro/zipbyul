# 실거래 원천 식별 조사

V31 설계 전 fixture와 저장된 raw payload에서 거래 단위 식별자를 확인하는 기록이다. 확인하지 못한 endpoint에 임의의 key를 적용하지 않는다.

| Endpoint | 확인 자료 | 안정적인 거래 ID | 취소 필드 | 현재 판단 |
| --- | --- | --- | --- | --- |
| `MOLIT_APT_TRADE` | `collector/fixtures/molit_apt_trade.json` | 확인되지 않음 | `cdealDay`, `cdealType` | `aptSeq`는 동일 단지의 정상·취소 행에서 같으므로 거래 ID로 사용할 수 없다. business fingerprint와 snapshot 내 occurrence가 필요하다. |
| `MOLIT_APT_PRESALE` | fixture 없음 | 미확인 | 미확인 | V31 구현 전 raw fixture 추가 필요 |
| `MOLIT_APT_RENT` | fixture 없음 | 미확인 | 미확인 | V31 구현 전 raw fixture 추가 필요 |
| `MOLIT_VILLA_TRADE` | fixture 없음 | 미확인 | 미확인 | V31 구현 전 raw fixture 추가 필요 |
| `MOLIT_VILLA_RENT` | fixture 없음 | 미확인 | 미확인 | V31 구현 전 raw fixture 추가 필요 |
| `MOLIT_OFFI_TRADE` | fixture 없음 | 미확인 | 미확인 | V31 구현 전 raw fixture 추가 필요 |
| `MOLIT_OFFI_RENT` | fixture 없음 | 미확인 | 미확인 | V31 구현 전 raw fixture 추가 필요 |

APT 매매 fixture에는 동일한 단지·면적·층·가격·계약일을 가진 정상 행과 `cdealType=O` 취소 행이 함께 존재한다. V31 collector는 이 공통 업무 필드의 fingerprint와 snapshot 내 occurrence를 identity로 사용하고, `cdealDay/cdealType`으로 기존 occurrence를 취소 전환한다.

다른 endpoint는 운영 raw payload에서 필드 존재 여부를 확인한 뒤 fixture를 비식별화해 추가한다. 전체 요청 URL과 `serviceKey`는 기록하지 않는다.
