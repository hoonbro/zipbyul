\set ON_ERROR_STOP on
\timing on

-- 로컬 회귀 비교용 단일 연결 warm-cache 측정이다. 운영 동시성 p95를 대체하지 않는다.
BEGIN TRANSACTION READ ONLY;
SET LOCAL TIME ZONE 'Asia/Seoul';
SET LOCAL statement_timeout = '60s';

DO $$
DECLARE
    target_user uuid;
    started_at timestamptz;
    samples double precision[] := ARRAY[]::double precision[];
    p50 double precision;
    p95 double precision;
BEGIN
    SELECT anonymous_id INTO target_user
    FROM notification_inbox
    GROUP BY anonymous_id
    ORDER BY count(*) DESC
    LIMIT 1;

    IF target_user IS NULL THEN
        RAISE NOTICE 'notification_inbox benchmark skipped: no V2 inbox rows';
        RETURN;
    END IF;

    FOR i IN 1..5 LOOP
        PERFORM id
        FROM notification_inbox
        WHERE anonymous_id = target_user
        ORDER BY created_at DESC, id DESC
        LIMIT 50;
    END LOOP;

    FOR i IN 1..30 LOOP
        started_at := clock_timestamp();
        PERFORM id
        FROM notification_inbox
        WHERE anonymous_id = target_user
        ORDER BY created_at DESC, id DESC
        LIMIT 50;
        samples := array_append(
            samples,
            extract(epoch FROM clock_timestamp() - started_at) * 1000
        );
    END LOOP;

    SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY value),
           percentile_cont(0.95) WITHIN GROUP (ORDER BY value)
    INTO p50, p95
    FROM unnest(samples) AS value;

    RAISE NOTICE 'notification_inbox sequential warm n=30 p50_ms=% p95_ms=%',
        round(p50::numeric, 3), round(p95::numeric, 3);
    IF p95 > 150 THEN
        RAISE EXCEPTION 'notification_inbox p95 budget exceeded: %ms > 150ms', p95;
    END IF;
END $$;

DO $$
DECLARE
    started_at timestamptz;
    samples double precision[] := ARRAY[]::double precision[];
    p50 double precision;
    p95 double precision;
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM housing_complex
        WHERE gu_name = '강남구' AND display_name ILIKE '%래미안%'
    ) THEN
        RAISE NOTICE 'complex_search benchmark skipped: no 강남구/래미안 registry rows';
        RETURN;
    END IF;

    FOR i IN 1..5 LOOP
        PERFORM id
        FROM housing_complex
        WHERE gu_name = '강남구'
          AND (display_name ILIKE '%래미안%' OR complex_norm ILIKE '%래미안%')
        ORDER BY CASE WHEN display_name ILIKE '래미안%' THEN 0 ELSE 1 END,
                 GREATEST(similarity(display_name, '래미안'),
                          similarity(complex_norm, '래미안')) DESC,
                 transaction_count DESC, last_contract_date DESC NULLS LAST
        LIMIT 20;
    END LOOP;

    FOR i IN 1..30 LOOP
        started_at := clock_timestamp();
        PERFORM id
        FROM housing_complex
        WHERE gu_name = '강남구'
          AND (display_name ILIKE '%래미안%' OR complex_norm ILIKE '%래미안%')
        ORDER BY CASE WHEN display_name ILIKE '래미안%' THEN 0 ELSE 1 END,
                 GREATEST(similarity(display_name, '래미안'),
                          similarity(complex_norm, '래미안')) DESC,
                 transaction_count DESC, last_contract_date DESC NULLS LAST
        LIMIT 20;
        samples := array_append(
            samples,
            extract(epoch FROM clock_timestamp() - started_at) * 1000
        );
    END LOOP;

    SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY value),
           percentile_cont(0.95) WITHIN GROUP (ORDER BY value)
    INTO p50, p95
    FROM unnest(samples) AS value;

    RAISE NOTICE 'complex_search sequential warm n=30 p50_ms=% p95_ms=%',
        round(p50::numeric, 3), round(p95::numeric, 3);
    IF p95 > 20 THEN
        RAISE EXCEPTION 'complex_search p95 budget exceeded: %ms > 20ms', p95;
    END IF;
END $$;

ROLLBACK;
