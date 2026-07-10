-- 집별 자체 산출 지수(주간): MARKET_TEMP(시장온도)·JEONSE_TEMP(전세온도)
-- 콜렉터 주간배치가 region(SEOUL/GYEONGGI)별로 산출·적재한다.
-- 참고용 파생지표라 외부 source_registry FK를 두지 않는다(메타·면책은 서빙 API 상수).
CREATE TABLE market_index_values (
  id           bigserial    PRIMARY KEY,
  index_code   varchar(20)  NOT NULL,          -- MARKET_TEMP / JEONSE_TEMP
  region       varchar(20)  NOT NULL,          -- SEOUL / GYEONGGI
  period_start date         NOT NULL,          -- 산출 대상 주의 월요일
  value        numeric(5,2) NOT NULL,          -- 0~100 (50=평년)
  band         varchar(10)  NOT NULL,          -- 냉각/안정/온기/과열
  components   jsonb,                           -- 구성요소 원시값(투명성)
  computed_at  timestamptz  NOT NULL DEFAULT now(),
  UNIQUE (index_code, region, period_start)
);

CREATE INDEX idx_market_index_values_series
  ON market_index_values(index_code, region, period_start);
