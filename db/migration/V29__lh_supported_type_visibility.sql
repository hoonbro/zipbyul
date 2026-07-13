-- V28 적용 후 지원 유형 판정을 정확한 원천 유형명으로 다시 맞춘다.
UPDATE housing_announcements
SET is_displayable = (COALESCE(summary_json ->> '유형', '') IN
    ('행복주택', '행복주택(신혼희망)', '국민임대', '매입임대', '전세임대',
     '공공분양', '분양주택', '공공분양(신혼희망)'))
WHERE source_code = 'LH_NOTICE';
