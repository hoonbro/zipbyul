-- 집별 V28 — 분양·단지형 임대·분산형 임대 공고의 표현 구조와 상세 데이터.
-- 기존 housing_announcements/announcement_unit은 하위 호환을 위해 유지한다.

ALTER TABLE housing_announcements
  ADD COLUMN presentation_type varchar(24),
  ADD COLUMN recruitment_type varchar(24),
  ADD COLUMN target_groups varchar(30)[] NOT NULL DEFAULT '{}',
  ADD COLUMN published_date date,
  ADD COLUMN notice_status varchar(30),
  ADD COLUMN is_displayable boolean NOT NULL DEFAULT true;

UPDATE housing_announcements
SET presentation_type = CASE
  WHEN supply_type IN ('PRIVATE_SALE', 'UNRANKED', 'OFFICETEL', 'PUBLIC_SALE') THEN 'SALE'
  WHEN supply_type IN ('HAPPY_HOUSE', 'NATIONAL_RENTAL', 'LONG_TERM_JEONSE') THEN 'COMPLEX_RENTAL'
  WHEN supply_type IN ('PURCHASE_RENTAL', 'JEONSE_RENTAL', 'YOUTH_SAFE_HOUSE') THEN 'SCATTERED_RENTAL'
  ELSE 'SALE'
END
WHERE presentation_type IS NULL;

ALTER TABLE housing_announcements
  ALTER COLUMN presentation_type SET NOT NULL,
  ALTER COLUMN presentation_type SET DEFAULT 'SALE';

-- 과거 목록 API의 기본값 처리로 토지·상가 등이 HAPPY_HOUSE로 저장된 행은 보존하되 숨긴다.
UPDATE housing_announcements
SET is_displayable = false
WHERE source_code = 'LH_NOTICE'
  AND COALESCE(summary_json ->> '유형', '') NOT IN
      ('행복주택', '행복주택(신혼희망)', '국민임대', '매입임대', '전세임대',
       '공공분양', '분양주택', '공분양(신혼희망)');

CREATE TABLE announcement_region (
  id              bigserial PRIMARY KEY,
  announcement_id bigint NOT NULL REFERENCES housing_announcements ON DELETE CASCADE,
  sido_name       varchar(30),
  gu_name         varchar(40) NOT NULL,
  is_primary      boolean NOT NULL DEFAULT false,
  UNIQUE (announcement_id, gu_name)
);
CREATE INDEX idx_ann_region_gu ON announcement_region(gu_name, announcement_id);

CREATE TABLE announcement_schedule (
  id              bigserial PRIMARY KEY,
  announcement_id bigint NOT NULL REFERENCES housing_announcements ON DELETE CASCADE,
  event_type      varchar(30) NOT NULL,
  starts_at       timestamptz,
  ends_at         timestamptz,
  label           varchar(100),
  UNIQUE (announcement_id, event_type)
);
CREATE INDEX idx_ann_schedule_start ON announcement_schedule(starts_at, event_type);

CREATE TABLE announcement_site (
  id              bigserial PRIMARY KEY,
  announcement_id bigint NOT NULL REFERENCES housing_announcements ON DELETE CASCADE,
  source_site_ref varchar(120),
  site_kind       varchar(20) NOT NULL DEFAULT 'COMPLEX',
  name            varchar(200),
  address         varchar(400),
  gu_name         varchar(40),
  dong_name       varchar(60),
  dedup_hash      varchar(64) NOT NULL,
  UNIQUE (dedup_hash)
);
CREATE INDEX idx_ann_site_ann ON announcement_site(announcement_id);
CREATE INDEX idx_ann_site_gu ON announcement_site(gu_name, announcement_id);

CREATE TABLE announcement_offering (
  id                bigserial PRIMARY KEY,
  site_id           bigint NOT NULL REFERENCES announcement_site ON DELETE CASCADE,
  target_group      varchar(30),
  house_type        varchar(80),
  area_m2           numeric(8,2),
  total_count       int,
  supply_count      int,
  waitlist_count    int,
  deposit_min_won   bigint,
  deposit_max_won   bigint,
  monthly_rent_min_won bigint,
  monthly_rent_max_won bigint,
  terms_text        text,
  dedup_hash        varchar(64) NOT NULL,
  UNIQUE (dedup_hash)
);
CREATE INDEX idx_ann_offering_site ON announcement_offering(site_id);

CREATE TABLE announcement_eligibility (
  id              bigserial PRIMARY KEY,
  announcement_id bigint NOT NULL REFERENCES housing_announcements ON DELETE CASCADE,
  target_group    varchar(30),
  priority_rank   varchar(30),
  rules_json      jsonb NOT NULL DEFAULT '{}',
  note            text,
  dedup_hash      varchar(64) NOT NULL,
  UNIQUE (dedup_hash)
);
CREATE INDEX idx_ann_eligibility_ann ON announcement_eligibility(announcement_id);

CREATE TABLE announcement_attachment (
  id              bigserial PRIMARY KEY,
  announcement_id bigint NOT NULL REFERENCES housing_announcements ON DELETE CASCADE,
  file_type       varchar(40),
  file_name       varchar(300) NOT NULL,
  file_url        varchar(600) NOT NULL,
  dedup_hash      varchar(64) NOT NULL,
  UNIQUE (dedup_hash)
);
CREATE INDEX idx_ann_attachment_ann ON announcement_attachment(announcement_id);
