#!/usr/bin/env bash
set -euo pipefail

base_url="${1:-http://127.0.0.1:8081}"
tmp_dir=$(mktemp -d)
anonymous_id=""

cleanup() {
  if [[ -n "${anonymous_id}" ]]; then
    curl -fsS -X DELETE \
      -H "X-Anonymous-Id: ${anonymous_id}" \
      "${base_url}/v1/me/data" >/dev/null || true
  fi
  rm -rf "${tmp_dir}"
}
trap cleanup EXIT

assert_phase0_headers() {
  local headers_file="$1"
  grep -Eiq '^Cache-Control:[[:space:]]*no-store([[:space:]]|$)' "${headers_file}"
  grep -Eiq '^Deprecation:[[:space:]]*true([[:space:]]|$)' "${headers_file}"
  if grep -Eiq '^(Sunset|Link):' "${headers_file}"; then
    echo "Sunset/Link 헤더는 Phase 0에서 보내면 안 됩니다." >&2
    return 1
  fi
}

fetch() {
  local name="$1"
  local path="$2"
  shift 2
  curl -fsS -D "${tmp_dir}/${name}.headers" \
    -o "${tmp_dir}/${name}.json" \
    "$@" "${base_url}${path}"
  assert_phase0_headers "${tmp_dir}/${name}.headers"
}

curl -fsS -X POST "${base_url}/v1/anonymous-users" \
  -o "${tmp_dir}/anonymous.json"
anonymous_id=$(jq -er '.anonymousId' "${tmp_dir}/anonymous.json")

fetch announcements "/v1/announcements?size=100"
jq -e '
  .items | all(.[];
    .marginGrade == null
    and .marginHouseType == null
    and .marginManwon == null
  )
' "${tmp_dir}/announcements.json" >/dev/null

announcement_id=$(jq -er '.items[0].id' "${tmp_dir}/announcements.json")
fetch announcement_detail "/v1/announcements/${announcement_id}"
jq -e '
  .marginGrade == null
  and .marginHouseType == null
  and .marginManwon == null
  and .margin == null
' "${tmp_dir}/announcement_detail.json" >/dev/null

fetch feed "/v1/feed/home" -H "X-Anonymous-Id: ${anonymous_id}"
jq -e '
  .urgentEvents | all(.[];
    .marginGrade == null
    and .marginHouseType == null
    and .marginManwon == null
  )
' "${tmp_dir}/feed.json" >/dev/null

fetch calendar "/v1/calendar"
jq -e 'all(.[]; .marginGrade == null)' "${tmp_dir}/calendar.json" >/dev/null

if grep -R -F -- '-3.3억' "${tmp_dir}" >/dev/null; then
  echo "청계 10차 legacy -3.3억 문구가 공개 응답에서 발견됐습니다." >&2
  exit 1
fi

echo "Legacy margin public smoke passed: announcements, detail, feed, calendar"
