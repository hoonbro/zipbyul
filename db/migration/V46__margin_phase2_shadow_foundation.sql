-- 안전마진 v2 Phase 2: SHADOW 전용 evaluation snapshot foundation.

CREATE TABLE margin_evaluation_batch (
  id bigserial PRIMARY KEY,
  formula_version varchar(80) NOT NULL,
  config_version varchar(80) NOT NULL,
  validation_policy_version varchar(80) NOT NULL,
  calculated_at timestamptz NOT NULL DEFAULT now(),
  calculation_date date NOT NULL,
  status varchar(20) NOT NULL
    CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED')),
  expected_announcement_count integer NOT NULL CHECK (expected_announcement_count >= 0),
  completed_announcement_count integer NOT NULL DEFAULT 0
    CHECK (completed_announcement_count >= 0),
  CHECK (completed_announcement_count <= expected_announcement_count)
);

CREATE TABLE margin_evaluation_announcement (
  id bigserial PRIMARY KEY,
  evaluation_batch_id bigint NOT NULL REFERENCES margin_evaluation_batch(id),
  announcement_id bigint NOT NULL REFERENCES housing_announcements(id),
  expected_primary_unit_count integer NOT NULL CHECK (expected_primary_unit_count >= 0),
  completed_primary_unit_count integer NOT NULL DEFAULT 0
    CHECK (completed_primary_unit_count >= 0),
  expected_reference_unit_count integer NOT NULL DEFAULT 0
    CHECK (expected_reference_unit_count >= 0),
  completed_reference_unit_count integer NOT NULL DEFAULT 0
    CHECK (completed_reference_unit_count >= 0),
  status varchar(20) NOT NULL
    CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED')),
  failed_gate_reasons jsonb NOT NULL DEFAULT '[]'::jsonb,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (evaluation_batch_id, announcement_id),
  UNIQUE (id, announcement_id),
  CHECK (jsonb_typeof(failed_gate_reasons) = 'array'),
  CHECK (completed_primary_unit_count <= expected_primary_unit_count),
  CHECK (completed_reference_unit_count <= expected_reference_unit_count)
);

CREATE TABLE margin_evaluation_subject (
  id bigserial PRIMARY KEY,
  evaluation_announcement_id bigint NOT NULL,
  announcement_id bigint NOT NULL REFERENCES housing_announcements(id),
  announcement_unit_id bigint NOT NULL REFERENCES announcement_unit(id),
  announcement_unit_revision_id bigint NOT NULL,
  reference_planned boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (evaluation_announcement_id, announcement_unit_id),
  UNIQUE (id, evaluation_announcement_id, announcement_id),
  UNIQUE (id, announcement_id, announcement_unit_id),
  FOREIGN KEY (evaluation_announcement_id, announcement_id)
    REFERENCES margin_evaluation_announcement(id, announcement_id),
  FOREIGN KEY (announcement_unit_revision_id, announcement_id, announcement_unit_id)
    REFERENCES announcement_unit_revision(id, announcement_id, announcement_unit_id)
);

CREATE TABLE margin_evaluation_snapshot (
  id bigserial PRIMARY KEY,
  evaluation_subject_id bigint NOT NULL,
  announcement_id bigint NOT NULL,
  announcement_unit_id bigint NOT NULL,
  evaluation_role varchar(20) NOT NULL CHECK (evaluation_role IN ('PRIMARY', 'REFERENCE')),
  valuation_basis varchar(50) NOT NULL,
  model_version varchar(80),
  validation_policy_version varchar(80),
  candidate_policy_id varchar(30),
  evidence_basis varchar(50),
  basis_months integer CHECK (basis_months IN (6, 12)),
  market_as_of_date date,
  evidence_cutoff_date date,
  comparable_end_date date,
  index_policy_version varchar(80),
  index_code varchar(80),
  index_reference_month char(7),
  captured_model_status varchar(20)
    CHECK (captured_model_status IN ('SHADOW', 'CALIBRATED', 'SUSPENDED')),
  price_verdict varchar(20)
    CHECK (price_verdict IN ('ATTRACTIVE', 'POSITIVE', 'UNCERTAIN', 'NEGATIVE', 'UNAVAILABLE')),
  unavailable_reason varchar(50),
  point_estimate_manwon numeric(20,8),
  evidence_p25_manwon numeric(20,8),
  evidence_p75_manwon numeric(20,8),
  calibration_low numeric(12,8),
  calibration_high numeric(12,8),
  market_low_manwon numeric(20,8),
  market_median_manwon numeric(20,8),
  market_high_manwon numeric(20,8),
  comparison_cost_low_manwon numeric(20,8),
  comparison_cost_high_manwon numeric(20,8),
  representative_comparison_cost_manwon numeric(20,8),
  margin_low_manwon numeric(20,8),
  margin_median_manwon numeric(20,8),
  margin_high_manwon numeric(20,8),
  conservative_margin_ratio numeric(12,8),
  transaction_count integer NOT NULL DEFAULT 0 CHECK (transaction_count >= 0),
  distinct_complex_count integer NOT NULL DEFAULT 0 CHECK (distinct_complex_count >= 0),
  price_range_coverage varchar(20),
  supply_cost_coverage varchar(40),
  market_price_coverage varchar(50),
  cost_upper_bound_verified boolean NOT NULL DEFAULT false,
  limitations jsonb NOT NULL DEFAULT '[]'::jsonb,
  failed_gate_reasons jsonb NOT NULL DEFAULT '[]'::jsonb,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (evaluation_subject_id, evaluation_role),
  UNIQUE (id, announcement_id, announcement_unit_id),
  FOREIGN KEY (evaluation_subject_id, announcement_id, announcement_unit_id)
    REFERENCES margin_evaluation_subject(id, announcement_id, announcement_unit_id),
  CHECK (valuation_basis IN ('CURRENT_COMPLETED_OWNERSHIP', 'COMPLETED_HOME_REFERENCE')),
  CHECK (captured_model_status IS NULL OR captured_model_status = 'SHADOW'),
  CHECK (jsonb_typeof(limitations) = 'array'),
  CHECK (jsonb_typeof(failed_gate_reasons) = 'array'),
  CHECK (
    (price_verdict = 'UNAVAILABLE' AND unavailable_reason IS NOT NULL)
    OR (price_verdict IS DISTINCT FROM 'UNAVAILABLE' AND unavailable_reason IS NULL)
  )
);

CREATE TABLE margin_evaluation_comparable (
  id bigserial PRIMARY KEY,
  evaluation_snapshot_id bigint NOT NULL REFERENCES margin_evaluation_snapshot(id),
  transaction_revision_id bigint NOT NULL REFERENCES transaction_revision(id),
  included boolean NOT NULL,
  inclusion_or_exclusion_reason varchar(80) NOT NULL,
  model_input_price numeric(20,8),
  time_adjusted_price numeric(20,8),
  candidate_value numeric(20,8),
  complex_id uuid,
  property_interest varchar(30),
  distance_m numeric(12,3),
  rank integer CHECK (rank IS NULL OR rank > 0),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (evaluation_snapshot_id, transaction_revision_id)
);

CREATE TABLE margin_evaluation_publication (
  id bigserial PRIMARY KEY,
  announcement_id bigint NOT NULL REFERENCES housing_announcements(id),
  publication_scope varchar(20) NOT NULL CHECK (publication_scope = 'SHADOW'),
  evaluation_announcement_id bigint NOT NULL,
  published_at timestamptz NOT NULL DEFAULT now(),
  supersedes_publication_id bigint,
  UNIQUE (evaluation_announcement_id),
  UNIQUE (id, announcement_id, publication_scope),
  FOREIGN KEY (evaluation_announcement_id, announcement_id)
    REFERENCES margin_evaluation_announcement(id, announcement_id),
  FOREIGN KEY (supersedes_publication_id, announcement_id, publication_scope)
    REFERENCES margin_evaluation_publication(id, announcement_id, publication_scope)
    DEFERRABLE INITIALLY IMMEDIATE
);

CREATE UNIQUE INDEX uq_margin_evaluation_publication_superseded
  ON margin_evaluation_publication(supersedes_publication_id)
  WHERE supersedes_publication_id IS NOT NULL;

CREATE TABLE margin_evaluation_publication_current (
  announcement_id bigint NOT NULL REFERENCES housing_announcements(id),
  publication_scope varchar(20) NOT NULL CHECK (publication_scope = 'SHADOW'),
  publication_id bigint NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (announcement_id, publication_scope),
  FOREIGN KEY (publication_id, announcement_id, publication_scope)
    REFERENCES margin_evaluation_publication(id, announcement_id, publication_scope)
);

COMMENT ON TABLE margin_evaluation_snapshot IS
  'Phase 2 내부 SHADOW 전용. PUBLIC scope와 사용자 API 소비는 후속 migration 전까지 DB 제약으로 금지';
