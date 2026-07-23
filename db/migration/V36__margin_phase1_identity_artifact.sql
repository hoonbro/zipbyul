-- 집별 안전마진 v2 Phase 1 공통 기반 1/3
-- PostGIS, immutable source artifact, canonical complex/project identity.

CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE margin_artifact_retention_policy (
  policy_version varchar(80) NOT NULL,
  retention_class varchar(40) NOT NULL
    CHECK (retention_class IN (
      'PUBLIC_EVIDENCE', 'MODEL_VALIDATION', 'SHADOW_CANDIDATE',
      'QUARANTINE_FAILED', 'TRANSIENT_TERMS_PENDING'
    )),
  retain_days integer NOT NULL CHECK (retain_days > 0),
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (policy_version, retention_class)
);

INSERT INTO margin_artifact_retention_policy
    (policy_version, retention_class, retain_days)
VALUES
  ('margin-artifact-v1', 'PUBLIC_EVIDENCE', 1825),
  ('margin-artifact-v1', 'MODEL_VALIDATION', 1825),
  ('margin-artifact-v1', 'SHADOW_CANDIDATE', 365),
  ('margin-artifact-v1', 'QUARANTINE_FAILED', 90),
  ('margin-artifact-v1', 'TRANSIENT_TERMS_PENDING', 30);

CREATE TABLE margin_source_artifact (
  id bigserial PRIMARY KEY,
  source_code varchar(40) NOT NULL REFERENCES source_registry(source_code),
  source_ref_id varchar(200) NOT NULL,
  content_hash char(64) NOT NULL
    CHECK (content_hash ~ '^[0-9a-f]{64}$'),
  byte_size bigint NOT NULL CHECK (byte_size >= 0),
  media_type varchar(120) NOT NULL,
  captured_at timestamptz NOT NULL,
  known_at timestamptz NOT NULL,
  storage_key varchar(600) NOT NULL,
  storage_version_id varchar(300) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (source_code, source_ref_id, content_hash),
  UNIQUE (id, source_code)
);

CREATE TABLE margin_source_artifact_verification_event (
  id bigserial PRIMARY KEY,
  source_artifact_id bigint NOT NULL
    REFERENCES margin_source_artifact(id),
  previous_status varchar(20)
    CHECK (previous_status IN ('PENDING', 'VERIFIED', 'FAILED', 'EXPIRED')),
  next_status varchar(20) NOT NULL
    CHECK (next_status IN ('PENDING', 'VERIFIED', 'FAILED', 'EXPIRED')),
  checked_at timestamptz NOT NULL,
  error text,
  supersedes_event_id bigint,
  actor varchar(200) NOT NULL,
  actor_issuer varchar(300) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, source_artifact_id),
  UNIQUE (id, source_artifact_id, next_status),
  FOREIGN KEY (supersedes_event_id, source_artifact_id)
    REFERENCES margin_source_artifact_verification_event(id, source_artifact_id)
    DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (
    (next_status = 'FAILED' AND error IS NOT NULL)
    OR (next_status <> 'FAILED' AND error IS NULL)
  )
);

CREATE UNIQUE INDEX uq_margin_artifact_verification_superseded
  ON margin_source_artifact_verification_event(supersedes_event_id)
  WHERE supersedes_event_id IS NOT NULL;

CREATE TABLE margin_source_artifact_verification_current (
  source_artifact_id bigint PRIMARY KEY
    REFERENCES margin_source_artifact(id),
  status varchar(20) NOT NULL
    CHECK (status IN ('PENDING', 'VERIFIED', 'FAILED', 'EXPIRED')),
  latest_event_id bigint NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now(),
  FOREIGN KEY (latest_event_id, source_artifact_id, status)
    REFERENCES margin_source_artifact_verification_event(
      id, source_artifact_id, next_status
    )
    DEFERRABLE INITIALLY IMMEDIATE
);

CREATE TABLE margin_source_artifact_terms_event (
  id bigserial PRIMARY KEY,
  source_artifact_id bigint NOT NULL
    REFERENCES margin_source_artifact(id),
  previous_status varchar(20)
    CHECK (previous_status IN ('PENDING', 'VERIFIED', 'REJECTED')),
  next_status varchar(20) NOT NULL
    CHECK (next_status IN ('PENDING', 'VERIFIED', 'REJECTED')),
  terms_reference varchar(600) NOT NULL,
  decided_at timestamptz NOT NULL,
  supersedes_event_id bigint,
  actor varchar(200) NOT NULL,
  actor_issuer varchar(300) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, source_artifact_id),
  UNIQUE (id, source_artifact_id, next_status, terms_reference),
  FOREIGN KEY (supersedes_event_id, source_artifact_id)
    REFERENCES margin_source_artifact_terms_event(id, source_artifact_id)
    DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (length(btrim(terms_reference)) > 0)
);

CREATE UNIQUE INDEX uq_margin_artifact_terms_superseded
  ON margin_source_artifact_terms_event(supersedes_event_id)
  WHERE supersedes_event_id IS NOT NULL;

CREATE TABLE margin_source_artifact_terms_current (
  source_artifact_id bigint PRIMARY KEY
    REFERENCES margin_source_artifact(id),
  status varchar(20) NOT NULL
    CHECK (status IN ('PENDING', 'VERIFIED', 'REJECTED')),
  terms_reference varchar(600) NOT NULL,
  latest_event_id bigint NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now(),
  FOREIGN KEY (
    latest_event_id, source_artifact_id, status, terms_reference
  ) REFERENCES margin_source_artifact_terms_event(
    id, source_artifact_id, next_status, terms_reference
  ) DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (length(btrim(terms_reference)) > 0)
);

CREATE TABLE margin_source_artifact_retention_event (
  id bigserial PRIMARY KEY,
  source_artifact_id bigint NOT NULL
    REFERENCES margin_source_artifact(id),
  action varchar(30) NOT NULL
    CHECK (action IN ('CLASSIFY', 'EXTEND', 'HOLD', 'RELEASE_HOLD', 'EXPIRE')),
  retention_class varchar(40) NOT NULL,
  retention_policy_version varchar(80) NOT NULL,
  retention_expires_at timestamptz NOT NULL,
  legal_hold boolean NOT NULL,
  effective_at timestamptz NOT NULL,
  supersedes_event_id bigint,
  actor varchar(200) NOT NULL,
  actor_issuer varchar(300) NOT NULL,
  actor_client_id varchar(200),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, source_artifact_id),
  UNIQUE (
    id, source_artifact_id, retention_class,
    retention_policy_version, retention_expires_at, legal_hold
  ),
  FOREIGN KEY (retention_policy_version, retention_class)
    REFERENCES margin_artifact_retention_policy(policy_version, retention_class),
  FOREIGN KEY (supersedes_event_id, source_artifact_id)
    REFERENCES margin_source_artifact_retention_event(id, source_artifact_id)
    DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (
    (action = 'HOLD' AND legal_hold)
    OR (action <> 'HOLD')
  ),
  CHECK (
    (action IN ('RELEASE_HOLD', 'EXPIRE') AND NOT legal_hold)
    OR (action NOT IN ('RELEASE_HOLD', 'EXPIRE'))
  )
);

CREATE UNIQUE INDEX uq_margin_artifact_retention_superseded
  ON margin_source_artifact_retention_event(supersedes_event_id)
  WHERE supersedes_event_id IS NOT NULL;

CREATE TABLE margin_source_artifact_retention_current (
  source_artifact_id bigint PRIMARY KEY
    REFERENCES margin_source_artifact(id),
  retention_class varchar(40) NOT NULL,
  retention_policy_version varchar(80) NOT NULL,
  retention_expires_at timestamptz NOT NULL,
  legal_hold boolean NOT NULL,
  latest_event_id bigint NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now(),
  FOREIGN KEY (
    latest_event_id, source_artifact_id, retention_class,
    retention_policy_version, retention_expires_at, legal_hold
  )
    REFERENCES margin_source_artifact_retention_event(
      id, source_artifact_id, retention_class,
      retention_policy_version, retention_expires_at, legal_hold
    )
    DEFERRABLE INITIALLY IMMEDIATE
);

CREATE FUNCTION validate_margin_artifact_verification_current()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
  event_supersedes_id bigint;
BEGIN
  SELECT supersedes_event_id
    INTO event_supersedes_id
    FROM margin_source_artifact_verification_event
   WHERE id = NEW.latest_event_id
     AND source_artifact_id = NEW.source_artifact_id;

  IF TG_OP = 'INSERT' AND event_supersedes_id IS NOT NULL THEN
    RAISE EXCEPTION 'artifact verification current must start at root event';
  ELSIF TG_OP = 'UPDATE'
     AND event_supersedes_id IS DISTINCT FROM OLD.latest_event_id THEN
    RAISE EXCEPTION 'artifact verification current must advance one event';
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER trg_margin_artifact_verification_current_guard
BEFORE INSERT OR UPDATE ON margin_source_artifact_verification_current
FOR EACH ROW EXECUTE FUNCTION validate_margin_artifact_verification_current();

CREATE FUNCTION validate_margin_artifact_terms_event()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
  previous_event margin_source_artifact_terms_event%ROWTYPE;
BEGIN
  IF NEW.supersedes_event_id IS NULL THEN
    IF NEW.previous_status IS NOT NULL OR NEW.next_status <> 'PENDING' THEN
      RAISE EXCEPTION 'artifact terms review must start at PENDING';
    END IF;
    RETURN NEW;
  END IF;

  SELECT *
    INTO previous_event
    FROM margin_source_artifact_terms_event
   WHERE id = NEW.supersedes_event_id
     AND source_artifact_id = NEW.source_artifact_id;

  IF NOT FOUND OR NEW.previous_status IS DISTINCT FROM previous_event.next_status THEN
    RAISE EXCEPTION 'artifact terms previous status mismatch';
  END IF;
  IF NOT (
    (previous_event.next_status = 'PENDING'
      AND NEW.next_status IN ('VERIFIED', 'REJECTED'))
    OR (previous_event.next_status = 'VERIFIED'
      AND NEW.next_status = 'REJECTED')
  ) THEN
    RAISE EXCEPTION 'invalid artifact terms transition: % -> %',
      previous_event.next_status, NEW.next_status;
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER trg_margin_artifact_terms_transition
BEFORE INSERT ON margin_source_artifact_terms_event
FOR EACH ROW EXECUTE FUNCTION validate_margin_artifact_terms_event();

CREATE FUNCTION validate_margin_artifact_terms_current()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
  event_supersedes_id bigint;
BEGIN
  SELECT supersedes_event_id
    INTO event_supersedes_id
    FROM margin_source_artifact_terms_event
   WHERE id = NEW.latest_event_id
     AND source_artifact_id = NEW.source_artifact_id;

  IF TG_OP = 'INSERT' AND event_supersedes_id IS NOT NULL THEN
    RAISE EXCEPTION 'artifact terms current must start at root event';
  ELSIF TG_OP = 'UPDATE'
     AND event_supersedes_id IS DISTINCT FROM OLD.latest_event_id THEN
    RAISE EXCEPTION 'artifact terms current must advance one event';
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER trg_margin_artifact_terms_current_guard
BEFORE INSERT OR UPDATE ON margin_source_artifact_terms_current
FOR EACH ROW EXECUTE FUNCTION validate_margin_artifact_terms_current();

CREATE FUNCTION validate_margin_artifact_retention_current()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
  event_supersedes_id bigint;
BEGIN
  SELECT supersedes_event_id
    INTO event_supersedes_id
    FROM margin_source_artifact_retention_event
   WHERE id = NEW.latest_event_id
     AND source_artifact_id = NEW.source_artifact_id;

  IF TG_OP = 'INSERT' AND event_supersedes_id IS NOT NULL THEN
    RAISE EXCEPTION 'artifact retention current must start at root event';
  ELSIF TG_OP = 'UPDATE'
     AND event_supersedes_id IS DISTINCT FROM OLD.latest_event_id THEN
    RAISE EXCEPTION 'artifact retention current must advance one event';
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER trg_margin_artifact_retention_current_guard
BEFORE INSERT OR UPDATE ON margin_source_artifact_retention_current
FOR EACH ROW EXECUTE FUNCTION validate_margin_artifact_retention_current();

CREATE FUNCTION reject_immutable_margin_row()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
  RAISE EXCEPTION '% is append-only', TG_TABLE_NAME
    USING ERRCODE = '55000';
END;
$$;

CREATE FUNCTION validate_margin_artifact_verification_event()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
  previous_event margin_source_artifact_verification_event%ROWTYPE;
BEGIN
  IF NEW.supersedes_event_id IS NULL THEN
    IF NEW.previous_status IS NOT NULL OR NEW.next_status <> 'PENDING' THEN
      RAISE EXCEPTION 'artifact verification must start at PENDING';
    END IF;
    RETURN NEW;
  END IF;

  SELECT *
    INTO previous_event
    FROM margin_source_artifact_verification_event
   WHERE id = NEW.supersedes_event_id
     AND source_artifact_id = NEW.source_artifact_id;

  IF NOT FOUND OR NEW.previous_status IS DISTINCT FROM previous_event.next_status THEN
    RAISE EXCEPTION 'artifact verification previous status mismatch';
  END IF;

  IF NOT (
    (previous_event.next_status = 'PENDING'
      AND NEW.next_status IN ('VERIFIED', 'FAILED', 'EXPIRED'))
    OR (previous_event.next_status = 'VERIFIED'
      AND NEW.next_status IN ('FAILED', 'EXPIRED'))
    OR (previous_event.next_status = 'FAILED'
      AND NEW.next_status IN ('PENDING', 'EXPIRED'))
  ) THEN
    RAISE EXCEPTION 'invalid artifact verification transition: % -> %',
      previous_event.next_status, NEW.next_status;
  END IF;

  RETURN NEW;
END;
$$;

CREATE TRIGGER trg_margin_artifact_verification_transition
BEFORE INSERT ON margin_source_artifact_verification_event
FOR EACH ROW EXECUTE FUNCTION validate_margin_artifact_verification_event();

CREATE FUNCTION validate_margin_artifact_retention_event()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
  previous_event margin_source_artifact_retention_event%ROWTYPE;
  policy_days integer;
  terms_status varchar(20);
BEGIN
  SELECT p.retain_days, a.status
    INTO policy_days, terms_status
    FROM margin_artifact_retention_policy p
    JOIN margin_source_artifact_terms_current a
      ON a.source_artifact_id = NEW.source_artifact_id
   WHERE p.policy_version = NEW.retention_policy_version
     AND p.retention_class = NEW.retention_class;

  IF terms_status <> 'VERIFIED'
     AND NEW.retention_class <> 'TRANSIENT_TERMS_PENDING' THEN
    RAISE EXCEPTION 'unverified source terms allow transient retention only';
  END IF;
  IF NEW.action IN ('CLASSIFY', 'EXTEND')
     AND NEW.retention_expires_at
       < NEW.effective_at + make_interval(days => policy_days) THEN
    RAISE EXCEPTION 'retention expiry is shorter than policy';
  END IF;

  IF NEW.supersedes_event_id IS NULL THEN
    IF NEW.action <> 'CLASSIFY' OR NEW.legal_hold THEN
      RAISE EXCEPTION 'artifact retention must start with CLASSIFY and no hold';
    END IF;
    RETURN NEW;
  END IF;

  SELECT *
    INTO previous_event
    FROM margin_source_artifact_retention_event
   WHERE id = NEW.supersedes_event_id
     AND source_artifact_id = NEW.source_artifact_id;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'artifact retention predecessor mismatch';
  END IF;
  IF previous_event.action = 'EXPIRE' THEN
    RAISE EXCEPTION 'expired artifact retention is terminal';
  END IF;
  IF NEW.action = 'EXTEND'
     AND NEW.retention_expires_at < previous_event.retention_expires_at THEN
    RAISE EXCEPTION 'EXTEND cannot shorten retention';
  END IF;
  IF NEW.action = 'RELEASE_HOLD' AND NOT previous_event.legal_hold THEN
    RAISE EXCEPTION 'cannot release an absent legal hold';
  END IF;
  IF NEW.action = 'EXPIRE'
     AND (previous_event.legal_hold OR NEW.retention_expires_at > NEW.effective_at) THEN
    RAISE EXCEPTION 'artifact cannot expire during hold or before retention end';
  END IF;

  RETURN NEW;
END;
$$;

CREATE TRIGGER trg_margin_artifact_retention_transition
BEFORE INSERT ON margin_source_artifact_retention_event
FOR EACH ROW EXECUTE FUNCTION validate_margin_artifact_retention_event();

CREATE TRIGGER trg_margin_source_artifact_immutable
BEFORE UPDATE OR DELETE ON margin_source_artifact
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_margin_artifact_verification_event_immutable
BEFORE UPDATE OR DELETE ON margin_source_artifact_verification_event
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_margin_artifact_terms_event_immutable
BEFORE UPDATE OR DELETE ON margin_source_artifact_terms_event
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_margin_artifact_retention_event_immutable
BEFORE UPDATE OR DELETE ON margin_source_artifact_retention_event
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_margin_artifact_verification_current_no_delete
BEFORE DELETE ON margin_source_artifact_verification_current
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_margin_artifact_terms_current_no_delete
BEFORE DELETE ON margin_source_artifact_terms_current
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_margin_artifact_retention_current_no_delete
BEFORE DELETE ON margin_source_artifact_retention_current
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();

CREATE TABLE housing_complex_canonical (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  property_type varchar(30) NOT NULL
    CHECK (property_type IN ('APARTMENT', 'OFFICETEL', 'MULTI_FAMILY', 'UNKNOWN')),
  identity_status varchar(20) NOT NULL DEFAULT 'UNVERIFIED'
    CHECK (identity_status IN ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  identity_source varchar(80) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE housing_complex_revision (
  id bigserial PRIMARY KEY,
  complex_id uuid NOT NULL REFERENCES housing_complex_canonical(id),
  bjd_code char(10) REFERENCES region_code(bjd_code),
  exact_address varchar(500),
  latitude numeric(9,6),
  longitude numeric(9,6),
  location geometry(Point, 4326)
    GENERATED ALWAYS AS (
      CASE
        WHEN latitude IS NULL THEN NULL
        ELSE ST_SetSRID(ST_MakePoint(longitude, latitude), 4326)
      END
    ) STORED,
  approval_date date,
  household_count integer CHECK (household_count > 0),
  identity_status varchar(20) NOT NULL
    CHECK (identity_status IN ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  identity_source varchar(80) NOT NULL,
  known_at timestamptz NOT NULL,
  supersedes_revision_id bigint,
  source_payload_id bigint,
  source_payload_hash char(64)
    CHECK (source_payload_hash IS NULL OR source_payload_hash ~ '^[0-9a-f]{64}$'),
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, complex_id),
  FOREIGN KEY (supersedes_revision_id, complex_id)
    REFERENCES housing_complex_revision(id, complex_id)
    DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (num_nonnulls(latitude, longitude) IN (0, 2)),
  CHECK (latitude IS NULL OR latitude BETWEEN -90 AND 90),
  CHECK (longitude IS NULL OR longitude BETWEEN -180 AND 180)
);

CREATE UNIQUE INDEX uq_housing_complex_revision_superseded
  ON housing_complex_revision(supersedes_revision_id)
  WHERE supersedes_revision_id IS NOT NULL;
CREATE INDEX idx_housing_complex_revision_known
  ON housing_complex_revision(complex_id, known_at DESC, id DESC);
CREATE INDEX idx_housing_complex_revision_location
  ON housing_complex_revision USING gist(location)
  WHERE location IS NOT NULL;
CREATE INDEX idx_housing_complex_revision_geography
  ON housing_complex_revision USING gist((location::geography))
  WHERE location IS NOT NULL;

CREATE TABLE housing_complex_source_alias_revision (
  id bigserial PRIMARY KEY,
  complex_id uuid NOT NULL REFERENCES housing_complex_canonical(id),
  source_code varchar(40) NOT NULL REFERENCES source_registry(source_code),
  source_complex_key varchar(200) NOT NULL,
  source_ref_id varchar(200),
  alias_action varchar(20) NOT NULL
    CHECK (alias_action IN ('UPSERT', 'RETRACT')),
  identity_review_status varchar(20) NOT NULL DEFAULT 'UNVERIFIED'
    CHECK (identity_review_status IN ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  reviewed_by varchar(200),
  reviewed_at timestamptz,
  known_at timestamptz NOT NULL,
  supersedes_revision_id bigint,
  source_payload_id bigint,
  source_payload_hash char(64)
    CHECK (source_payload_hash IS NULL OR source_payload_hash ~ '^[0-9a-f]{64}$'),
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, complex_id, source_code, source_complex_key),
  FOREIGN KEY (
    supersedes_revision_id, complex_id, source_code, source_complex_key
  ) REFERENCES housing_complex_source_alias_revision(
    id, complex_id, source_code, source_complex_key
  ) DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (
    (identity_review_status = 'UNVERIFIED'
      AND reviewed_by IS NULL AND reviewed_at IS NULL)
    OR (identity_review_status <> 'UNVERIFIED'
      AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL)
  )
);

CREATE UNIQUE INDEX uq_housing_complex_alias_superseded
  ON housing_complex_source_alias_revision(supersedes_revision_id)
  WHERE supersedes_revision_id IS NOT NULL;
CREATE INDEX idx_housing_complex_alias_lookup
  ON housing_complex_source_alias_revision(
    source_code, source_complex_key, known_at DESC, id DESC
  );

CREATE TABLE housing_project (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  project_key varchar(160) NOT NULL UNIQUE,
  property_type varchar(30) NOT NULL
    CHECK (property_type IN ('APARTMENT', 'OFFICETEL', 'MULTI_FAMILY', 'UNKNOWN')),
  identity_status varchar(20) NOT NULL DEFAULT 'UNVERIFIED'
    CHECK (identity_status IN ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  identity_source varchar(80) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE housing_project_revision (
  id bigserial PRIMARY KEY,
  project_id uuid NOT NULL REFERENCES housing_project(id),
  bjd_code char(10) REFERENCES region_code(bjd_code),
  exact_address varchar(500),
  latitude numeric(9,6),
  longitude numeric(9,6),
  location geometry(Point, 4326)
    GENERATED ALWAYS AS (
      CASE
        WHEN latitude IS NULL THEN NULL
        ELSE ST_SetSRID(ST_MakePoint(longitude, latitude), 4326)
      END
    ) STORED,
  planned_move_in_ym char(7)
    CHECK (planned_move_in_ym IS NULL OR planned_move_in_ym ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
  planned_household_count integer CHECK (planned_household_count > 0),
  occupancy_state varchar(20) NOT NULL
    CHECK (occupancy_state IN ('PRE_OCCUPANCY', 'POST_OCCUPANCY', 'UNKNOWN')),
  identity_status varchar(20) NOT NULL
    CHECK (identity_status IN ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  identity_source varchar(80) NOT NULL,
  known_at timestamptz NOT NULL,
  supersedes_revision_id bigint,
  source_payload_id bigint,
  source_payload_hash char(64)
    CHECK (source_payload_hash IS NULL OR source_payload_hash ~ '^[0-9a-f]{64}$'),
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, project_id),
  FOREIGN KEY (supersedes_revision_id, project_id)
    REFERENCES housing_project_revision(id, project_id)
    DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (num_nonnulls(latitude, longitude) IN (0, 2)),
  CHECK (latitude IS NULL OR latitude BETWEEN -90 AND 90),
  CHECK (longitude IS NULL OR longitude BETWEEN -180 AND 180)
);

CREATE UNIQUE INDEX uq_housing_project_revision_superseded
  ON housing_project_revision(supersedes_revision_id)
  WHERE supersedes_revision_id IS NOT NULL;
CREATE INDEX idx_housing_project_revision_known
  ON housing_project_revision(project_id, known_at DESC, id DESC);
CREATE INDEX idx_housing_project_revision_location
  ON housing_project_revision USING gist(location)
  WHERE location IS NOT NULL;
CREATE INDEX idx_housing_project_revision_geography
  ON housing_project_revision USING gist((location::geography))
  WHERE location IS NOT NULL;

CREATE TABLE housing_project_source_alias_revision (
  id bigserial PRIMARY KEY,
  project_id uuid NOT NULL REFERENCES housing_project(id),
  source_code varchar(40) NOT NULL REFERENCES source_registry(source_code),
  source_project_key varchar(200),
  house_manage_no varchar(100),
  pblanc_no varchar(100),
  source_ref_id varchar(200) NOT NULL,
  alias_action varchar(20) NOT NULL
    CHECK (alias_action IN ('UPSERT', 'RETRACT')),
  known_at timestamptz NOT NULL,
  supersedes_revision_id bigint,
  source_payload_id bigint,
  source_payload_hash char(64)
    CHECK (source_payload_hash IS NULL OR source_payload_hash ~ '^[0-9a-f]{64}$'),
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  identity_review_status varchar(20) NOT NULL DEFAULT 'UNVERIFIED'
    CHECK (identity_review_status IN ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  reviewed_by varchar(200),
  reviewed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, project_id, source_code, source_ref_id),
  FOREIGN KEY (supersedes_revision_id, project_id, source_code, source_ref_id)
    REFERENCES housing_project_source_alias_revision(
      id, project_id, source_code, source_ref_id
    ) DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (
    (identity_review_status = 'UNVERIFIED'
      AND reviewed_by IS NULL AND reviewed_at IS NULL)
    OR (identity_review_status <> 'UNVERIFIED'
      AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL)
  )
);

CREATE UNIQUE INDEX uq_housing_project_alias_superseded
  ON housing_project_source_alias_revision(supersedes_revision_id)
  WHERE supersedes_revision_id IS NOT NULL;
CREATE INDEX idx_housing_project_alias_lookup
  ON housing_project_source_alias_revision(
    source_code, source_ref_id, known_at DESC, id DESC
  );

CREATE TABLE housing_project_complex_crosswalk_revision (
  id bigserial PRIMARY KEY,
  project_id uuid NOT NULL REFERENCES housing_project(id),
  complex_id uuid NOT NULL REFERENCES housing_complex_canonical(id),
  crosswalk_status varchar(20) NOT NULL
    CHECK (crosswalk_status IN ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  identity_source varchar(80) NOT NULL,
  known_at timestamptz NOT NULL,
  supersedes_revision_id bigint,
  reviewed_by varchar(200),
  reviewed_at timestamptz,
  source_payload_id bigint,
  source_payload_hash char(64)
    CHECK (source_payload_hash IS NULL OR source_payload_hash ~ '^[0-9a-f]{64}$'),
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, project_id, complex_id),
  FOREIGN KEY (supersedes_revision_id, project_id, complex_id)
    REFERENCES housing_project_complex_crosswalk_revision(id, project_id, complex_id)
    DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (
    (crosswalk_status = 'UNVERIFIED'
      AND reviewed_by IS NULL AND reviewed_at IS NULL)
    OR (crosswalk_status <> 'UNVERIFIED'
      AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL)
  )
);

CREATE UNIQUE INDEX uq_housing_project_complex_crosswalk_superseded
  ON housing_project_complex_crosswalk_revision(supersedes_revision_id)
  WHERE supersedes_revision_id IS NOT NULL;
CREATE INDEX idx_project_complex_crosswalk_lookup
  ON housing_project_complex_crosswalk_revision(
    project_id, complex_id, known_at DESC, id DESC
  );

CREATE TABLE market_area (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  policy_version varchar(80) NOT NULL,
  name varchar(160) NOT NULL,
  boundary geometry(MultiPolygon, 4326),
  rule_hash char(64)
    CHECK (rule_hash IS NULL OR rule_hash ~ '^[0-9a-f]{64}$'),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (policy_version, name),
  CHECK (num_nonnulls(boundary, rule_hash) = 1)
);

CREATE INDEX idx_market_area_boundary
  ON market_area USING gist(boundary)
  WHERE boundary IS NOT NULL;

CREATE TABLE market_area_membership_revision (
  id bigserial PRIMARY KEY,
  market_area_id uuid NOT NULL REFERENCES market_area(id),
  entity_type varchar(20) NOT NULL
    CHECK (entity_type IN ('COMPLEX', 'PROJECT')),
  complex_id uuid REFERENCES housing_complex_canonical(id),
  project_id uuid REFERENCES housing_project(id),
  membership_action varchar(20) NOT NULL
    CHECK (membership_action IN ('UPSERT', 'RETRACT')),
  known_at timestamptz NOT NULL,
  supersedes_revision_id bigint,
  source_payload_id bigint,
  source_payload_hash char(64)
    CHECK (source_payload_hash IS NULL OR source_payload_hash ~ '^[0-9a-f]{64}$'),
  source_artifact_id bigint REFERENCES margin_source_artifact(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, market_area_id, entity_type),
  UNIQUE (id, complex_id),
  UNIQUE (id, project_id),
  FOREIGN KEY (supersedes_revision_id, market_area_id, entity_type)
    REFERENCES market_area_membership_revision(id, market_area_id, entity_type)
    DEFERRABLE INITIALLY IMMEDIATE,
  CHECK (
    (entity_type = 'COMPLEX' AND complex_id IS NOT NULL AND project_id IS NULL)
    OR (entity_type = 'PROJECT' AND project_id IS NOT NULL AND complex_id IS NULL)
  )
);

CREATE UNIQUE INDEX uq_market_area_membership_superseded
  ON market_area_membership_revision(supersedes_revision_id)
  WHERE supersedes_revision_id IS NOT NULL;
CREATE INDEX idx_market_area_membership_complex
  ON market_area_membership_revision(
    complex_id, known_at DESC, id DESC
  ) WHERE complex_id IS NOT NULL;
CREATE INDEX idx_market_area_membership_project
  ON market_area_membership_revision(
    project_id, known_at DESC, id DESC
  ) WHERE project_id IS NOT NULL;

ALTER TABLE housing_complex
  ADD COLUMN canonical_complex_id uuid
    REFERENCES housing_complex_canonical(id);

CREATE UNIQUE INDEX uq_housing_complex_canonical_link
  ON housing_complex(canonical_complex_id)
  WHERE canonical_complex_id IS NOT NULL;

CREATE TRIGGER trg_housing_complex_revision_immutable
BEFORE UPDATE OR DELETE ON housing_complex_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_housing_complex_alias_revision_immutable
BEFORE UPDATE OR DELETE ON housing_complex_source_alias_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_housing_project_revision_immutable
BEFORE UPDATE OR DELETE ON housing_project_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_housing_project_alias_revision_immutable
BEFORE UPDATE OR DELETE ON housing_project_source_alias_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_housing_project_crosswalk_revision_immutable
BEFORE UPDATE OR DELETE ON housing_project_complex_crosswalk_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();
CREATE TRIGGER trg_market_area_membership_revision_immutable
BEFORE UPDATE OR DELETE ON market_area_membership_revision
FOR EACH ROW EXECUTE FUNCTION reject_immutable_margin_row();

COMMENT ON TABLE housing_complex_canonical IS
  'source 수명주기와 분리된 UUID canonical 단지. 기존 housing_complex는 검색 read model';
COMMENT ON TABLE margin_source_artifact IS
  'content-addressed immutable 원문 metadata. 실제 바이트는 private object storage에 보존';
