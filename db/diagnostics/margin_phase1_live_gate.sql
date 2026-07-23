\set ON_ERROR_STOP on
\if :{?strict_rone}
\else
  \set strict_rone false
\endif

BEGIN TRANSACTION READ ONLY;
SET LOCAL TIME ZONE 'Asia/Seoul';
SET LOCAL statement_timeout = '60s';

\echo '== Phase 1 source adapter latest runs =='
SELECT DISTINCT ON (source_code)
       source_code,
       status,
       attempted_count,
       succeeded_count,
       failed_count,
       fetched_count,
       new_count,
       excluded_count,
       started_at,
       finished_at,
       details_json - ARRAY[
         'rows_by_sigungu',
         'complete_months',
         'requested_months'
       ] AS details
FROM collect_job_log
WHERE source_code IN ('REB_COMPLEX_IDENTITY', 'REB_RONE_APT_INDEX', 'JUSO_COORDINATE')
ORDER BY source_code, id DESC;

\echo '== R-ONE snapshot coverage =='
WITH coverage AS (
  SELECT base_month,
         count(DISTINCT index_code) AS gu_count
  FROM market_index_snapshots
  WHERE index_code LIKE 'RONE_APT_SALE_%'
  GROUP BY base_month
)
SELECT count(*) AS observed_month_count,
       count(*) FILTER (WHERE gu_count = 25) AS complete_month_count,
       min(base_month) AS earliest_base_month,
       max(base_month) AS latest_base_month,
       min(gu_count) AS minimum_gu_count,
       max(gu_count) AS maximum_gu_count
FROM coverage;

SELECT base_month, gu_count
FROM (
  SELECT base_month,
         count(DISTINCT index_code) AS gu_count
  FROM market_index_snapshots
  WHERE index_code LIKE 'RONE_APT_SALE_%'
  GROUP BY base_month
) coverage
WHERE gu_count <> 25
ORDER BY base_month;

\echo '== R-ONE known-at and correction audit =='
SELECT count(DISTINCT index_code) AS gu_count,
       count(DISTINCT base_month) AS month_count,
       min(base_month) AS earliest_base_month,
       max(base_month) AS latest_base_month,
       min(first_seen_at) AS first_seen_min,
       max(known_at) AS known_at_max,
       count(*) FILTER (WHERE revision_no > 1) AS correction_revision_count,
       count(*) FILTER (WHERE published_at IS NOT NULL) AS published_at_count
FROM market_index_revision
WHERE index_code LIKE 'RONE_APT_SALE_%';

\echo '== Canonical complex current coverage =='
WITH current_revision AS (
  SELECT revision.*
  FROM housing_complex_revision revision
  WHERE NOT EXISTS (
    SELECT 1
    FROM housing_complex_revision next_revision
    WHERE next_revision.supersedes_revision_id = revision.id
  )
)
SELECT count(*) AS canonical_count,
       count(*) FILTER (WHERE bjd_code IS NOT NULL) AS bjd_count,
       count(*) FILTER (WHERE exact_address IS NOT NULL) AS address_count,
       count(*) FILTER (WHERE location IS NOT NULL) AS coordinate_count,
       count(*) FILTER (WHERE approval_date IS NOT NULL) AS approval_date_count,
       count(*) FILTER (WHERE household_count IS NOT NULL) AS household_count,
       count(*) FILTER (WHERE identity_status = 'VERIFIED') AS verified_count,
       count(*) FILTER (WHERE identity_status = 'UNVERIFIED') AS unverified_count
FROM current_revision;

\echo '== JUSO coordinate match and retry inventory =='
SELECT status,
       count(*) AS count,
       min(last_attempted_at) AS first_attempted_at,
       max(last_attempted_at) AS last_attempted_at,
       min(retry_after) AS next_retry_at
FROM housing_complex_geocode_status
GROUP BY status
ORDER BY status;

WITH current_revision AS (
  SELECT revision.*
  FROM housing_complex_revision revision
  WHERE NOT EXISTS (
    SELECT 1
    FROM housing_complex_revision next_revision
    WHERE next_revision.supersedes_revision_id = revision.id
  )
)
SELECT count(*) FILTER (WHERE identity_source = 'JUSO_COORDINATE') AS juso_coordinate_count,
       count(*) FILTER (
         WHERE location IS NOT NULL
           AND (latitude NOT BETWEEN 37.0 AND 38.0
                OR longitude NOT BETWEEN 126.0 AND 128.0)
       ) AS outside_seoul_coordinate_count,
       count(*) FILTER (
         WHERE location IS NOT NULL AND identity_status = 'VERIFIED'
       ) AS coordinate_verified_count
FROM current_revision;

\echo '== Identity conflict and review inventory =='
SELECT details_json->>'identity_conflicts' AS last_identity_conflicts,
       details_json->>'legacy_links' AS last_legacy_links,
       details_json->>'missing_coordinates' AS last_missing_coordinates,
       finished_at
FROM collect_job_log
WHERE source_code = 'REB_COMPLEX_IDENTITY'
ORDER BY id DESC
LIMIT 1;

WITH current_revision AS (
  SELECT revision.*
  FROM housing_complex_revision revision
  WHERE NOT EXISTS (
    SELECT 1
    FROM housing_complex_revision next_revision
    WHERE next_revision.supersedes_revision_id = revision.id
  )
),
candidate AS (
  SELECT revision.complex_id,
         revision.display_name AS official_name,
         revision.exact_address AS official_address,
         registry.id AS legacy_complex_id,
         registry.display_name AS legacy_name,
         registry.canonical_complex_id AS linked_canonical_complex_id,
         CASE
           WHEN registry.canonical_complex_id IS NULL THEN 'UNLINKED_NAME_CANDIDATE'
           WHEN registry.canonical_complex_id = revision.complex_id THEN 'LINKED'
           ELSE 'LEGACY_ALREADY_LINKED'
         END AS review_reason
  FROM current_revision revision
  JOIN region_code region
    ON region.bjd_code = revision.bjd_code
  JOIN housing_complex registry
    ON registry.gu_name = region.gu_name
   AND registry.complex_norm = regexp_replace(
         revision.display_name,
         '[[:space:]()0-9차]',
         '',
         'g'
       )
  WHERE revision.display_name IS NOT NULL
)
SELECT review_reason, count(*) AS count
FROM candidate
GROUP BY review_reason
ORDER BY review_reason;

WITH current_revision AS (
  SELECT revision.*
  FROM housing_complex_revision revision
  WHERE NOT EXISTS (
    SELECT 1
    FROM housing_complex_revision next_revision
    WHERE next_revision.supersedes_revision_id = revision.id
  )
),
current_alias AS (
  SELECT alias.*
  FROM housing_complex_source_alias_revision alias
  WHERE alias.source_code = 'REB_COMPLEX_IDENTITY'
    AND alias.alias_action = 'UPSERT'
    AND NOT EXISTS (
      SELECT 1
      FROM housing_complex_source_alias_revision next_alias
      WHERE next_alias.supersedes_revision_id = alias.id
    )
)
SELECT alias.source_complex_key,
       revision.display_name AS official_name,
       revision.exact_address AS official_address,
       registry.id AS legacy_complex_id,
       registry.display_name AS legacy_name,
       registry.canonical_complex_id AS linked_canonical_complex_id,
       revision.complex_id AS candidate_canonical_complex_id
FROM current_revision revision
JOIN current_alias alias
  ON alias.complex_id = revision.complex_id
JOIN region_code region
  ON region.bjd_code = revision.bjd_code
JOIN housing_complex registry
  ON registry.gu_name = region.gu_name
 AND registry.complex_norm = regexp_replace(
       revision.display_name,
       '[[:space:]()0-9차]',
       '',
       'g'
     )
WHERE revision.display_name IS NOT NULL
  AND registry.canonical_complex_id IS DISTINCT FROM revision.complex_id
ORDER BY alias.source_complex_key
LIMIT 50;

WITH current_crosswalk AS (
  SELECT revision.*
  FROM housing_project_complex_crosswalk_revision revision
  WHERE NOT EXISTS (
    SELECT 1
    FROM housing_project_complex_crosswalk_revision next_revision
    WHERE next_revision.supersedes_revision_id = revision.id
  )
)
SELECT crosswalk_status, count(*) AS count
FROM current_crosswalk
GROUP BY crosswalk_status
ORDER BY crosswalk_status;

SELECT count(*) AS legacy_registry_count,
       count(*) FILTER (WHERE canonical_complex_id IS NOT NULL) AS legacy_linked_count,
       count(*) FILTER (WHERE canonical_complex_id IS NULL) AS legacy_unlinked_count
FROM housing_complex;

\echo '== PostGIS geography index plan =='
EXPLAIN (COSTS OFF)
SELECT id
FROM housing_complex_revision
WHERE location IS NOT NULL
  AND ST_DWithin(
    location::geography,
    ST_SetSRID(ST_MakePoint(127.0276, 37.4979), 4326)::geography,
    2000
  );

WITH latest_rone AS (
  SELECT status, details_json
  FROM collect_job_log
  WHERE source_code = 'REB_RONE_APT_INDEX'
  ORDER BY id DESC
  LIMIT 1
),
coverage AS (
  SELECT base_month,
         count(DISTINCT index_code) AS gu_count
  FROM market_index_snapshots
  WHERE index_code LIKE 'RONE_APT_SALE_%'
  GROUP BY base_month
)
SELECT EXISTS (
         SELECT 1
         FROM latest_rone
         WHERE status = 'SUCCESS'
           AND details_json->>'evaluation_eligible' = 'false'
       )
       AND count(*) FILTER (WHERE gu_count = 25) >= 36
       AND count(*) FILTER (WHERE gu_count <> 25) = 0
       AS rone_live_coverage_ok
FROM coverage \gset

\if :strict_rone
  \if :rone_live_coverage_ok
    \echo 'R-ONE live coverage gate passed; evaluation remains disabled.'
  \else
    \echo 'R-ONE live coverage gate failed.'
    DO $$ BEGIN
      RAISE EXCEPTION 'R-ONE live coverage gate failed';
    END $$;
  \endif
\endif

ROLLBACK;
