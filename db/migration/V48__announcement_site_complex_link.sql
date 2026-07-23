-- 다단지 공고 Phase 2: announcement_site를 단지 레지스트리(housing_complex)에 결합한다.
-- 결합 키는 registry와 동일한 (gu_name, complex_norm) 자연키. FK 대신 문자열 키를 쓰는 이유는
-- 공고가 그 단지의 첫 실거래보다 먼저 들어올 수 있어 housing_complex 행이 아직 없을 수 있고,
-- 기존 housing_announcements.complex_norm(V10)과 같은 패턴을 유지하기 위함이다.
-- COMPLEX 사이트만 결합한다(PROPERTY=매입임대 산재 물건은 아파트 실거래 레지스트리와 무관).
ALTER TABLE announcement_site ADD COLUMN complex_norm varchar(120);

-- 기존 사이트 백필: normalize_complex_name(collector)·housing_complex와 동일한 정규화 규칙.
UPDATE announcement_site
SET complex_norm = nullif(regexp_replace(name, '[[:space:]()0-9차]', '', 'g'), '')
WHERE site_kind = 'COMPLEX' AND name IS NOT NULL;

-- 단지 → 공고 역방향 조회용(단지 상세의 진행중 공고, 검색 뱃지 union).
CREATE INDEX idx_announcement_site_complex
    ON announcement_site (gu_name, complex_norm)
    WHERE complex_norm IS NOT NULL;
