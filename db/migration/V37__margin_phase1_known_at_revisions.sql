-- 집별 안전마진 v2 Phase 1 공통 기반 2/3
-- 공고/주택형/거래/지수의 source-neutral known-at revision.

ALTER TABLE housing_announcements
  ADD COLUMN project_id uuid REFERENCES housing_project(id),
  ADD COLUMN property_type varchar(30) NOT NULL DEFAULT 'UNKNOWN'
    CHECK (property_type IN ('APARTMENT', 'OFFICETEL', 'MULTI_FAMILY', 'UNKNOWN')),
  ADD COLUMN property_interest varchar(30) NOT NULL DEFAULT 'UNKNOWN'
    CHECK (property_interest IN (
      'COMPLETED_OWNERSHIP', 'PRESALE_RIGHT', 'OCCUPANCY_RIGHT', 'UNKNOWN'
    )),
  ADD COLUMN resupply_reason varchar(30) NOT NULL DEFAULT 'UNKNOWN'
    CHECK (resupply_reason IN (
      'INITIAL_SUPPLY', 'REMAINDER', 'CONTRACT_CANCELLATION',
      'ILLEGAL_ACT_REISSUE', 'OPTIONAL_SUPPLY', 'UNKNOWN'
    )),
  ADD COLUMN occupancy_state varchar(20) NOT NULL DEFAULT 'UNKNOWN'
    CHECK (occupancy_state IN ('PRE_OCCUPANCY', 'POST_OCCUPANCY', 'UNKNOWN'));

-- source endpoint 자체가 APT로 고정된 기존 행만 상품을 backfill한다.
UPDATE housing_announcements
   SET property_type = 'APARTMENT'
 WHERE source_code IN ('APPLYHOME_APT', 'APPLYHOME_UNRANKED');

CREATE INDEX idx_housing_announcements_project
  ON housing_announcements(project_id)
  WHERE project_id IS NOT NULL;

CREATE TABLE housing_announcement_classification_revision (
  id bigserial PRIMARY KEY,
  announcement_id bigint NOT NULL REFERENCES housing_announcements(id),
  project_id uuid NOT NULL REFERENCES housing_project(id),
  property_interest varchar(30) NOT NULL
    CHECK (property_interest IN (
      'COMPLETED_OWNERSHIP', 'PRESALE_RIGHT', 'OCCUPANCY_RIGHT', 'UNKNOWN'
    )),
  resupply_reason varchar(30) NOT NULL
    CHECK (resupply_reason IN (
      'INITIAL_SUPPLY', 'REMAINDER', 'CONTRACT_CANCELLATION',
      'ILLEGAL_ACT_REISSUE', 'OPTIONAL_SUPPLY', 'UNKNOWN'
    )),
  occupancy_state varchar(20) NOT NULL
    CHECK (occupancy_state IN ('PRE_OCCUPANCY', 'POST_OCCUPANCY', 'UNKNOWN')),
  known_at timestamptz NOT NULL,
  supersedes_revision_id bigint,
  source_payload_id bigint,
  source_payload_hash char(64)
    CHECK (source_payload_hash IS NULL OR source_payload_hash ~ '^[0-9a-f]{64}$'),
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, announcement_id, project_id),
  FOREIGN KEY (supersedes_revision_id, announcement_id, project_id)
    REFERENCES housing_announcement_classification_revision(
      id, announcement_id, project_id
    ) DEFERRABLE INITIALLY IMMEDIATE
);

CREATE UNIQUE INDEX uq_announcement_classification_superseded
  ON housing_announcement_classification_revision(supersedes_revision_id)
  WHERE supersedes_revision_id IS NOT NULL;
CREATE INDEX idx_announcement_classification_known
  ON housing_announcement_classification_revision(
    announcement_id, known_at DESC, id DESC
  );

CREATE TABLE announcement_unit_revision (
  id bigserial PRIMARY KEY,
  announcement_id bigint NOT NULL REFERENCES housing_announcements(id),
  announcement_unit_id bigint NOT NULL REFERENCES announcement_unit(id),
  revision_no integer NOT NULL CHECK (revision_no > 0),
  house_type varchar(40),
  exclusive_area_m2 numeric(7,2) CHECK (exclusive_area_m2 > 0),
  supply_count integer CHECK (supply_count >= 0),
  known_at timestamptz NOT NULL,
  supersedes_revision_id bigint,
  revision_action varchar(20) NOT NULL
    CHECK (revision_action IN ('UPSERT', 'RETRACT')),
  source_payload_id bigint,
  source_payload_hash char(64)
    CHECK (source_payload_hash IS NULL OR source_payload_hash ~ '^[0-9a-f]{64}$'),
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (announcement_unit_id, revision_no),
  UNIQUE (id, announcement_id, announcement_unit_id),
  FOREIGN KEY (supersedes_revision_id, announcement_id, announcement_unit_id)
    REFERENCES announcement_unit_revision(
      id, announcement_id, announcement_unit_id
    ) DEFERRABLE INITIALLY IMMEDIATE
);

CREATE UNIQUE INDEX uq_announcement_unit_revision_superseded
  ON announcement_unit_revision(supersedes_revision_id)
  WHERE supersedes_revision_id IS NOT NULL;
CREATE INDEX idx_announcement_unit_revision_known
  ON announcement_unit_revision(
    announcement_unit_id, known_at DESC, revision_no DESC, id DESC
  );

INSERT INTO announcement_unit_revision
    (announcement_id, announcement_unit_id, revision_no, house_type,
     exclusive_area_m2, supply_count, known_at, revision_action)
SELECT announcement_id, id, 1, house_type, area_m2, supply_count,
       collected_at, 'UPSERT'
  FROM announcement_unit;

CREATE TABLE announcement_unit_price_tier_revision (
  id bigserial PRIMARY KEY,
  announcement_id bigint NOT NULL REFERENCES housing_announcements(id),
  announcement_unit_id bigint NOT NULL REFERENCES announcement_unit(id),
  source_tier_key varchar(200) NOT NULL,
  price_manwon bigint NOT NULL CHECK (price_manwon > 0),
  required_fixed_option_manwon bigint CHECK (required_fixed_option_manwon >= 0),
  comparison_cost_manwon bigint CHECK (comparison_cost_manwon > 0),
  available_count integer CHECK (available_count >= 0),
  floor_min integer,
  floor_max integer,
  building_dong varchar(80),
  source_attachment_ref varchar(600)
    CHECK (
      source_attachment_ref IS NULL
      OR source_attachment_ref !~* '(servicekey|api[_-]?key|token)='
    ),
  source_row_hash char(64) NOT NULL
    CHECK (source_row_hash ~ '^[0-9a-f]{64}$'),
  known_at timestamptz NOT NULL,
  supersedes_revision_id bigint,
  revision_action varchar(20) NOT NULL
    CHECK (revision_action IN ('UPSERT', 'RETRACT')),
  source_payload_id bigint,
  source_payload_hash char(64)
    CHECK (source_payload_hash IS NULL OR source_payload_hash ~ '^[0-9a-f]{64}$'),
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  dedup_hash char(64) NOT NULL
    CHECK (dedup_hash ~ '^[0-9a-f]{64}$'),
  extraction_confidence numeric(5,4)
    CHECK (extraction_confidence BETWEEN 0 AND 1),
  review_status varchar(20) NOT NULL DEFAULT 'UNVERIFIED'
    CHECK (review_status IN ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  reviewed_by varchar(200),
  reviewed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (dedup_hash),
  UNIQUE (id, announcement_id, announcement_unit_id),
  FOREIGN KEY (supersedes_revision_id, announcement_id, announcement_unit_id)
    REFERENCES announcement_unit_price_tier_revision(
      id, announcement_id, announcement_unit_id
    ) DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (floor_min IS NULL OR floor_max IS NULL OR floor_min <= floor_max),
  CHECK (
    comparison_cost_manwon IS NULL
    OR (
      required_fixed_option_manwon IS NOT NULL
      AND comparison_cost_manwon = price_manwon + required_fixed_option_manwon
    )
  ),
  CHECK (
    (review_status = 'UNVERIFIED'
      AND reviewed_by IS NULL AND reviewed_at IS NULL)
    OR (review_status <> 'UNVERIFIED'
      AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL)
  )
);

CREATE UNIQUE INDEX uq_announcement_price_tier_superseded
  ON announcement_unit_price_tier_revision(supersedes_revision_id)
  WHERE supersedes_revision_id IS NOT NULL;
CREATE INDEX idx_announcement_price_tier_known
  ON announcement_unit_price_tier_revision(
    announcement_unit_id, known_at DESC, id DESC
  );

CREATE TABLE announcement_unit_cost_coverage_revision (
  id bigserial PRIMARY KEY,
  announcement_id bigint NOT NULL REFERENCES housing_announcements(id),
  announcement_unit_id bigint NOT NULL REFERENCES announcement_unit(id),
  price_range_coverage varchar(20) NOT NULL
    CHECK (price_range_coverage IN ('FULL', 'RANGE_ONLY', 'TOP_ONLY', 'UNKNOWN')),
  supply_cost_coverage varchar(40) NOT NULL
    CHECK (supply_cost_coverage IN (
      'BASE_SUPPLY_ONLY', 'SUPPLY_PLUS_REQUIRED_OPTIONS', 'UNKNOWN'
    )),
  cost_upper_bound_manwon bigint CHECK (cost_upper_bound_manwon > 0),
  cost_upper_bound_method varchar(50)
    CHECK (cost_upper_bound_method IN (
      'ALL_TIER_MAX', 'SUPPLY_HIGH_PLUS_GLOBAL_OPTION_MAX', 'NO_REQUIRED_OPTION'
    )),
  cost_upper_bound_verified boolean NOT NULL DEFAULT false,
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  source_row_hash char(64)
    CHECK (source_row_hash IS NULL OR source_row_hash ~ '^[0-9a-f]{64}$'),
  review_status varchar(20) NOT NULL DEFAULT 'UNVERIFIED'
    CHECK (review_status IN ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  reviewed_by varchar(200),
  reviewed_at timestamptz,
  known_at timestamptz NOT NULL,
  supersedes_revision_id bigint,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, announcement_id, announcement_unit_id),
  FOREIGN KEY (supersedes_revision_id, announcement_id, announcement_unit_id)
    REFERENCES announcement_unit_cost_coverage_revision(
      id, announcement_id, announcement_unit_id
    ) DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (
    NOT cost_upper_bound_verified
    OR (
      cost_upper_bound_manwon IS NOT NULL
      AND cost_upper_bound_method IS NOT NULL
      AND source_artifact_id IS NOT NULL
      AND source_row_hash IS NOT NULL
      AND review_status = 'VERIFIED'
    )
  ),
  CHECK (
    (review_status = 'UNVERIFIED'
      AND reviewed_by IS NULL AND reviewed_at IS NULL)
    OR (review_status <> 'UNVERIFIED'
      AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL)
  )
);

CREATE UNIQUE INDEX uq_announcement_cost_coverage_superseded
  ON announcement_unit_cost_coverage_revision(supersedes_revision_id)
  WHERE supersedes_revision_id IS NOT NULL;
CREATE INDEX idx_announcement_cost_coverage_known
  ON announcement_unit_cost_coverage_revision(
    announcement_unit_id, known_at DESC, id DESC
  );

ALTER TABLE real_estate_transactions
  ADD COLUMN property_type varchar(30) NOT NULL DEFAULT 'UNKNOWN'
    CHECK (property_type IN ('APARTMENT', 'OFFICETEL', 'MULTI_FAMILY', 'UNKNOWN')),
  ADD COLUMN property_interest varchar(30) NOT NULL DEFAULT 'UNKNOWN'
    CHECK (property_interest IN (
      'COMPLETED_OWNERSHIP', 'PRESALE_RIGHT', 'OCCUPANCY_RIGHT', 'UNKNOWN'
    )),
  ADD COLUMN complex_id uuid REFERENCES housing_complex_canonical(id),
  ADD COLUMN project_id uuid REFERENCES housing_project(id),
  ADD COLUMN identity_status varchar(20) NOT NULL DEFAULT 'UNVERIFIED'
    CHECK (identity_status IN ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  ADD CONSTRAINT ck_transaction_single_identity
    CHECK (num_nonnulls(complex_id, project_id) <= 1);

UPDATE real_estate_transactions
   SET property_type = CASE
     WHEN source_code LIKE 'MOLIT_APT_%' THEN 'APARTMENT'
     WHEN source_code LIKE 'MOLIT_OFFI_%' THEN 'OFFICETEL'
     WHEN source_code LIKE 'MOLIT_VILLA_%' THEN 'MULTI_FAMILY'
     ELSE 'UNKNOWN'
   END;

UPDATE real_estate_transactions
   SET property_interest = 'COMPLETED_OWNERSHIP'
 WHERE source_code = 'MOLIT_APT_TRADE'
   AND trade_type = 'SALE';

ALTER TABLE real_estate_transactions
  DROP CONSTRAINT IF EXISTS real_estate_transactions_source_status_check;
ALTER TABLE real_estate_transactions
  ADD CONSTRAINT real_estate_transactions_source_status_check
  CHECK (source_status IN ('ACTIVE', 'CORRECTED', 'CANCELLED'));

CREATE INDEX idx_transaction_canonical_complex
  ON real_estate_transactions(complex_id, contract_date DESC)
  WHERE complex_id IS NOT NULL AND cancelled = false;
CREATE INDEX idx_transaction_project
  ON real_estate_transactions(project_id, contract_date DESC)
  WHERE project_id IS NOT NULL AND cancelled = false;

CREATE TABLE transaction_revision (
  id bigserial PRIMARY KEY,
  transaction_id bigint NOT NULL REFERENCES real_estate_transactions(id),
  revision_no integer NOT NULL CHECK (revision_no > 0),
  source_code varchar(40) NOT NULL REFERENCES source_registry(source_code),
  source_item_key varchar(160),
  source_occurrence integer NOT NULL CHECK (source_occurrence > 0),
  property_type varchar(30) NOT NULL
    CHECK (property_type IN ('APARTMENT', 'OFFICETEL', 'MULTI_FAMILY', 'UNKNOWN')),
  property_interest varchar(30) NOT NULL
    CHECK (property_interest IN (
      'COMPLETED_OWNERSHIP', 'PRESALE_RIGHT', 'OCCUPANCY_RIGHT', 'UNKNOWN'
    )),
  trade_type varchar(10) NOT NULL
    CHECK (trade_type IN ('SALE', 'JEONSE', 'MONTHLY', 'PRESALE')),
  bjd_code char(10) NOT NULL REFERENCES region_code(bjd_code),
  complex_id uuid REFERENCES housing_complex_canonical(id),
  project_id uuid REFERENCES housing_project(id),
  identity_status varchar(20) NOT NULL
    CHECK (identity_status IN ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  complex_name varchar(120),
  area_m2 numeric(7,2),
  floor integer,
  build_year smallint,
  price_manwon bigint,
  contract_date date NOT NULL,
  dealing_type varchar(20),
  source_status varchar(20) NOT NULL
    CHECK (source_status IN ('ACTIVE', 'CORRECTED', 'CANCELLED')),
  cancelled_at date,
  known_at timestamptz NOT NULL,
  supersedes_revision_id bigint,
  raw_payload_id bigint,
  payload_hash char(64)
    CHECK (payload_hash IS NULL OR payload_hash ~ '^[0-9a-f]{64}$'),
  source_snapshot_id bigint REFERENCES transaction_source_snapshot(id),
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (transaction_id, revision_no),
  UNIQUE (id, transaction_id),
  UNIQUE (id, complex_id),
  UNIQUE (id, project_id),
  FOREIGN KEY (supersedes_revision_id, transaction_id)
    REFERENCES transaction_revision(id, transaction_id)
    DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (num_nonnulls(complex_id, project_id) <= 1)
);

CREATE UNIQUE INDEX uq_transaction_revision_superseded
  ON transaction_revision(supersedes_revision_id)
  WHERE supersedes_revision_id IS NOT NULL;
CREATE INDEX idx_transaction_revision_known
  ON transaction_revision(
    transaction_id, known_at DESC, revision_no DESC, id DESC
  );
CREATE INDEX idx_transaction_revision_candidate
  ON transaction_revision(
    property_type, property_interest, bjd_code, contract_date DESC
  ) WHERE source_status = 'ACTIVE';

INSERT INTO transaction_revision
    (transaction_id, revision_no, source_code, source_item_key, source_occurrence,
     property_type, property_interest, trade_type, bjd_code, complex_id, project_id,
     identity_status, complex_name, area_m2, floor, build_year, price_manwon,
     contract_date, dealing_type, source_status, cancelled_at, known_at,
     source_snapshot_id)
SELECT id, 1, source_code, source_item_key, source_occurrence,
       property_type, property_interest, trade_type, bjd_code, complex_id, project_id,
       identity_status, complex_name, area_m2, floor, build_year, price_manwon,
       contract_date, dealing_type, source_status, cancelled_at,
       CASE WHEN cancelled THEN collected_at ELSE first_seen_at END,
       reconciliation_batch_id
  FROM real_estate_transactions;

CREATE TABLE transaction_price_component (
  id bigserial PRIMARY KEY,
  transaction_revision_id bigint NOT NULL UNIQUE
    REFERENCES transaction_revision(id),
  distribution_price_manwon bigint CHECK (distribution_price_manwon >= 0),
  required_fixed_option_price_manwon bigint
    CHECK (required_fixed_option_price_manwon >= 0),
  elective_option_price_manwon bigint CHECK (elective_option_price_manwon >= 0),
  premium_or_discount_manwon bigint,
  total_reported_price_manwon bigint CHECK (total_reported_price_manwon > 0),
  normalized_right_price_manwon bigint CHECK (normalized_right_price_manwon > 0),
  market_price_coverage varchar(50) NOT NULL
    CHECK (market_price_coverage IN (
      'COMPLETED_ASSET_TRANSACTION_PRICE', 'TOTAL_REPORTED_RIGHT_PRICE',
      'RIGHT_COMPONENTS_NORMALIZED', 'UNKNOWN'
    )),
  normalization_policy_version varchar(100),
  component_reconciliation_status varchar(30) NOT NULL
    CHECK (component_reconciliation_status IN (
      'NOT_CHECKED', 'RECONCILED', 'MISMATCH'
    )),
  source_payload_hash char(64)
    CHECK (source_payload_hash IS NULL OR source_payload_hash ~ '^[0-9a-f]{64}$'),
  source_payload_id bigint,
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, transaction_revision_id),
  CHECK (
    market_price_coverage <> 'RIGHT_COMPONENTS_NORMALIZED'
    OR (
      normalized_right_price_manwon IS NOT NULL
      AND normalization_policy_version IS NOT NULL
      AND component_reconciliation_status = 'RECONCILED'
    )
  ),
  CHECK (
    normalized_right_price_manwon IS NULL
    OR market_price_coverage = 'RIGHT_COMPONENTS_NORMALIZED'
  )
);

-- 권리 의미 PoC 전에는 총 신고액만 보존하고 normalization은 비활성 상태로 둔다.
INSERT INTO transaction_price_component
    (transaction_revision_id, total_reported_price_manwon,
     market_price_coverage, component_reconciliation_status)
SELECT id, price_manwon, 'TOTAL_REPORTED_RIGHT_PRICE', 'NOT_CHECKED'
  FROM transaction_revision
 WHERE trade_type = 'PRESALE'
   AND price_manwon > 0;

CREATE TABLE market_index_revision (
  id bigserial PRIMARY KEY,
  index_code varchar(80) NOT NULL REFERENCES market_indices(index_code),
  base_month char(7) NOT NULL
    CHECK (base_month ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
  revision_no integer NOT NULL CHECK (revision_no > 0),
  value numeric(18,6) NOT NULL,
  published_at timestamptz,
  first_seen_at timestamptz NOT NULL,
  known_at timestamptz NOT NULL,
  supersedes_revision_id bigint,
  source_payload_hash char(64)
    CHECK (source_payload_hash IS NULL OR source_payload_hash ~ '^[0-9a-f]{64}$'),
  source_snapshot_id bigint,
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (index_code, base_month, revision_no),
  UNIQUE (id, index_code, base_month),
  FOREIGN KEY (supersedes_revision_id, index_code, base_month)
    REFERENCES market_index_revision(id, index_code, base_month)
    DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (known_at >= first_seen_at OR published_at IS NOT NULL)
);

CREATE UNIQUE INDEX uq_market_index_revision_superseded
  ON market_index_revision(supersedes_revision_id)
  WHERE supersedes_revision_id IS NOT NULL;
CREATE INDEX idx_market_index_revision_known
  ON market_index_revision(
    index_code, base_month, known_at DESC, revision_no DESC, id DESC
  );

INSERT INTO market_index_revision
    (index_code, base_month, revision_no, value, first_seen_at, known_at)
SELECT index_code, base_month, 1, value, collected_at, collected_at
  FROM market_index_snapshots;

CREATE TRIGGER trg_announcement_classification_revision_immutable
BEFORE UPDATE OR DELETE ON housing_announcement_classification_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_announcement_unit_revision_immutable
BEFORE UPDATE OR DELETE ON announcement_unit_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_announcement_price_tier_revision_immutable
BEFORE UPDATE OR DELETE ON announcement_unit_price_tier_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_announcement_cost_coverage_revision_immutable
BEFORE UPDATE OR DELETE ON announcement_unit_cost_coverage_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_transaction_revision_immutable
BEFORE UPDATE OR DELETE ON transaction_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_transaction_price_component_immutable
BEFORE UPDATE OR DELETE ON transaction_price_component
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_market_index_revision_immutable
BEFORE UPDATE OR DELETE ON market_index_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();

COMMENT ON COLUMN real_estate_transactions.property_interest IS
  '최신 read model. PRESALE은 DATA-01 통과 전 UNKNOWN이며 transaction_revision이 계산 SSOT';
COMMENT ON TABLE transaction_revision IS
  'known_at 기준 append-only 실거래 이력. 기존 read model의 Phase 1 시작 snapshot을 V37에서 생성';
