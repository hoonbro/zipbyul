-- K-apt 공동주택 기본정보를 실거래 단지 레지스트리에 연결한다.
-- 이름·시군구가 유일하게 일치하는 아파트만 collector가 값을 채운다.

INSERT INTO source_registry
    (source_code, name, grade, collect_type, license, base_url)
VALUES
    ('KAPT_BASIC', '국토교통부 공동주택 기본정보', 'A', 'API',
     '이용허락범위 제한 없음',
     'https://apis.data.go.kr/1613000/AptBasisInfoServiceV4')
ON CONFLICT (source_code) DO NOTHING;

ALTER TABLE housing_complex
  ADD COLUMN kapt_code varchar(20),
  ADD COLUMN household_count integer CHECK (household_count > 0),
  ADD COLUMN household_count_updated_at timestamptz;

CREATE UNIQUE INDEX idx_housing_complex_kapt_code
  ON housing_complex(kapt_code)
  WHERE kapt_code IS NOT NULL;

CREATE INDEX idx_housing_complex_household_count
  ON housing_complex(household_count)
  WHERE household_count IS NOT NULL;

COMMENT ON COLUMN housing_complex.kapt_code IS
  'K-apt 단지코드. 시군구+정규화 단지명이 양쪽에서 유일할 때만 연결';
COMMENT ON COLUMN housing_complex.household_count IS
  'K-apt 공동주택 기본정보 kaptdaCnt 총세대수';
