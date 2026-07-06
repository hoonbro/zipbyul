# 리디자인 목업 스냅샷 (Claude Design)

- 출처: https://claude.ai/design/p/85c74fbe-1018-434c-9bcb-815e67044ca5 ("Zipbyul 프론트 디자인 리디자인")
- 스냅샷: 2026-07-06 — 리디자인 개발 기준 버전. 디자인 측 수정은 이 스냅샷을 갱신해야 반영된 것으로 본다.
- 보는 법: 브라우저로 `.dc.html`을 열면 렌더됨(`support.js`가 같은 폴더에 있어야 함).
  인라인 스타일 HTML이라 파일 자체가 픽셀 스펙 — 색/간격/카피를 grep으로 추출 가능.

| 파일 | 내용 |
|---|---|
| `ZipByul Screens.dc.html` | 화면 68개 전체 (W/M/F/R/RG/C/S/E/X/T/B/Y/K/N/P/G/D/O 시리즈) |
| `ZipByul Color Palette.dc.html` | 디자인 토큰 — 색·타이포·간격·radius·엘리베이션·아이콘·모션·상태·차트·접근성 |
| `ZipByul User Flow.dc.html` | 화면 간 플로우·푸시 리텐션 루프 (랜딩은 M2/W1 홈 — 기획안 확정 기준) |
| `support.js` | .dc.html 렌더 런타임 (generated — 수정 금지) |

`ZipByul Directions.dc.html`은 시안 탐색용(2a GRADE 채택, 2b ORBIT 폐기)이라 **의도적으로 제외**.
관련 기획안: `docs/planning/집별_프론트리디자인기획안_v1.md`, `집별_백엔드보완기획안_v1.md`
