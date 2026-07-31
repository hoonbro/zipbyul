-- 집별 안전마진 Phase 2 — canonical 단지의 실거래 매칭 키
--
-- 실거래(MOLIT)에는 canonical 단지 UUID가 없고 자치구·법정동·지번·단지명만 있다.
-- 레거시 검색 레지스트리(housing_complex)의 complex_norm은 숫자를 제거하는 lossy 규칙이라
-- 마곡엠밸리1~12단지, 목동신시가지1~14, 상계주공1~13(고층)처럼 서로 다른 단지가 한 행으로
-- 붕괴한다. identity 브리지로 쓰면 다른 단지의 거래가 붙으므로 사용하지 않는다.
--
-- 대신 head revision의 공식 주소에서 (자치구, 법정동, 지번)을 뽑고, 그 키가 자치구 안에서
-- 유일할 때만 identity급으로 인정한다. 지번을 못 쓰는 경우에 한해 단지명이 자치구 안에서
-- 유일할 때만 이름급으로 인정한다. 둘 다 모호하면 어떤 거래도 자동 연결하지 않는다.
--
-- 이름 정규화는 괄호 구간과 공백만 제거하고 숫자는 보존한다. 원천 표기 흔들림
-- ('주공아파트 5단지'='주공아파트5단지', '장안현대홈타운(336)'='장안현대홈타운')은 흡수하되
-- 차수와 단지 번호('래미안2차'≠'래미안3차', '목동신시가지1'≠'목동신시가지2')는 구분한다.
CREATE VIEW margin_complex_match_key AS
WITH head AS (
  SELECT DISTINCT ON (revision.complex_id)
         revision.complex_id,
         revision.display_name,
         revision.exact_address,
         revision.bjd_code
  FROM housing_complex_revision revision
  WHERE NOT EXISTS (
    SELECT 1 FROM housing_complex_revision next_revision
    WHERE next_revision.supersedes_revision_id = revision.id
  )
  ORDER BY revision.complex_id, revision.known_at DESC, revision.id DESC
), keyed AS (
  SELECT head.complex_id,
         head.display_name,
         region.gu_name,
         nullif(split_part(head.exact_address, ' ', 3), '') AS dong_name,
         nullif(split_part(head.exact_address, ' ', 4), '') AS jibun,
         nullif(
           regexp_replace(
             regexp_replace(head.display_name, '\([^)]*\)', '', 'g'),
             '[[:space:]]', '', 'g'
           ), ''
         ) AS complex_norm
  FROM head
  JOIN region_code region ON region.bjd_code = head.bjd_code
)
SELECT keyed.complex_id,
       keyed.display_name,
       keyed.gu_name,
       keyed.dong_name,
       keyed.jibun,
       keyed.complex_norm,
       keyed.dong_name IS NOT NULL
         AND keyed.jibun IS NOT NULL
         AND count(*) FILTER (WHERE keyed.jibun IS NOT NULL)
             OVER (PARTITION BY keyed.gu_name, keyed.dong_name, keyed.jibun) = 1
         AS jibun_unique,
       keyed.complex_norm IS NOT NULL
         AND count(*) FILTER (WHERE keyed.complex_norm IS NOT NULL)
             OVER (PARTITION BY keyed.gu_name, keyed.complex_norm) = 1
         AS name_unique
FROM keyed;

COMMENT ON VIEW margin_complex_match_key IS
  '실거래를 canonical 단지에 붙일 때 쓰는 안전한 매칭 키. 자치구 안에서 유일한 지번(identity급) '
  '또는 유일한 단지명(이름급)만 인정하며, 모호하면 두 플래그가 모두 false다. 이름 정규화는 '
  '괄호 구간과 공백만 제거하고 숫자는 보존해 차수·단지 번호를 구분한다. '
  '사람이 승인한 단지에 한해 collector가 이 키로 실거래를 연결한다.';
