#!/usr/bin/env bash
# Runs the 1 GB case locally with a fixed clock and mock services. Needs jq and uuidgen.
set -euo pipefail

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp"/{bin,scripts,samples/ingest}
cp "$(dirname "$0")/load-test.sh" "$tmp/samples/ingest/"
cd "$tmp"
printf '#!/bin/sh\nexit 0\n' > bin/aws
printf '#!/bin/sh\necho mock\n' > scripts/add-distributor-account-aws.sh
chmod +x bin/aws scripts/add-distributor-account-aws.sh
export PATH="$tmp/bin:$PATH" API=http://example.invalid GB=1 LC_ALL=C

# Source the copy from a script in the same directory so its account helper is also a stub.
cat > samples/ingest/run.sh <<'BASH'
terraform() { echo mock; }
ffmpeg() { :; }
date() { echo "$((${START:-1767225540} + 60))"; }
sleep() { [[ -z "${polled:-}" ]] || exit 2; polled=yes; }
# Capture the generated filenames instead of making S3 copies.
xargs() { cut -d / -f 5 > files; }
curl() {
  case "${!#}" in
    */distributors)
      jq -r .name > name
      echo '{"id":"mock"}' ;;
    */ingest-batches)
      jq -n --arg batch "$BATCH" --argjson n "$accepted" '
        [{distributorId:"mock", batchId:$batch, status:"DONE", accepted:$n, failed:(2-$n),
          rejected:0, pending:0, detectedAt:"2026-01-01T00:00:01Z", finishedAt:"2026-01-01T00:00:20Z"}]' ;;
    */uploads)
      jq -Rn --argjson n "$accepted" --argjson done "$succeeded" '
        [inputs][0:($n*12)] | to_entries | map({filename:.value, status:"READY",
          transcode:{status:(if .key < $done then "SUCCEEDED" else "FAILED" end)}})' < files ;;
  esac
}
source samples/ingest/load-test.sh
BASH

run() {
  local status=0
  accepted="$1" succeeded="$2" bash samples/ingest/run.sh > result 2>&1 || status=$?
  if (( $2 == 24 )); then
    [[ $status == 0 && "$(cat result)" == *"Throughput: 60.00 GB per hour"* ]]
  else
    [[ $status == 1 && "$(cat result)" == *"$2 of 24 tracks"* && "$(cat result)" != *"Throughput:"* ]]
  fi || { cat result >&2; exit 1; }
}

run 2 24
first_name="$(cat name)"
first_file="$(head -n 1 files)"
run 2 24
[[ "$first_name" != "$(cat name)" ]] || { echo "Distributor name reused" >&2; exit 1; }
[[ "$first_file" != "$(head -n 1 files)" ]] || { echo "File name reused" >&2; exit 1; }
run 1 12
run 2 23
run 0 0
echo "Load test checks passed."
