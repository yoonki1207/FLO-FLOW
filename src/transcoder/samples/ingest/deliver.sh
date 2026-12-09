#!/usr/bin/env bash
# Sends the sample deliveries in this folder to a running api, to see the ingest work end to end.
#
#   samples/ingest/deliver.sh                              the api at http://localhost:8080
#   API=http://localhost:9090 samples/ingest/deliver.sh    an api somewhere else
#
# Needs ffmpeg, curl, and jq. Start the infrastructure and the three apps first; without the
# worker and the transcode-worker the deliveries are stored but no track ever becomes playable.
#
# It registers two distributors, A with a contract that has no end and B with one that ended,
# and sends six deliveries:
#
#   1. album.json to A                    201. Tracks 1 and 2 become playable. The worker rejects
#                                         track 3, whose WAV file holds ADPCM audio, not PCM.
#   2. single-same-isrc.json to A         201. Its track has the ISRC of the album's first track.
#   3. single-future.json to A            201. Transcoded, but not playable before 2027-01-01.
#   4. single-expired-contract.json to B  201. Transcoded, but never playable: B's contract ended.
#   5. album.json to A again              409. A already delivered it.
#   6. single-missing-file.json to A,     400. The answer names the missing file, and nothing
#      without its second file            is stored.
#
# Each run registers new distributors, under names with the time in them, so it can be repeated.
# The audio is made in a temporary folder that is removed at the end.
set -euo pipefail

API="${API:-http://localhost:8080}"
HERE="$(cd "$(dirname "$0")" && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# Makes a 3-second tone under the given file name; ffmpeg picks WAV or FLAC by the extension.
# A name with "adpcm" in it gets ADPCM audio: the file starts like any WAV, so the api accepts
# it, but the worker accepts only PCM in a WAV and rejects it.
# -nostdin stops ffmpeg from reading key presses from standard input. Here that input is the
# list of file names the loop in deliver reads, and ffmpeg 6.1 and older can eat the first
# letter of the next name.
make_audio() {
  if [[ "$1" == *adpcm* ]]; then
    ffmpeg -nostdin -v error -y -f lavfi -i "sine=frequency=440:duration=3" -c:a adpcm_ms "$WORK/$1"
  else
    ffmpeg -nostdin -v error -y -f lavfi -i "sine=frequency=440:duration=3" "$WORK/$1"
  fi
}

# register <name> <contractStartsAt> <contractEndsAt, or "" for no end>: prints the new id.
register() {
  jq -n --arg name "$1" --arg start "$2" --arg end "$3" \
      '{name: $name, contractStartsAt: $start, contractEndsAt: (if $end == "" then null else $end end)}' |
    curl -sS --fail-with-body -H 'Content-Type: application/json' -d @- "$API/api/v1/distributors" |
    jq -r '.id'
}

# deliver <label> <distributor id> <metadata file> [file name to leave out]
# Sends the metadata file and one audio file per fileName in it as one multipart request. The
# metadata part must say it is JSON, or the api answers 415.
deliver() {
  local label="$1" distributor="$2" metadata="$HERE/$3" left_out="${4:-}"
  local parts=(-F "metadata=@$metadata;type=application/json")
  local name
  while IFS= read -r name; do
    if [[ "$name" != "$left_out" ]]; then
      make_audio "$name"
      parts+=(-F "files=@$WORK/$name")
    fi
  done < <(jq -r '.soundRecordings[].fileName' "$metadata")

  local response status body
  response="$(curl -sS -w '\n%{http_code}' "${parts[@]}" "$API/api/v1/distributors/$distributor/releases")"
  status="${response##*$'\n'}"
  body="${response%$'\n'*}"
  if [[ "$status" == 201 ]]; then
    echo "$label: HTTP $status, release $(jq -r '.id' <<<"$body")"
    RELEASES+=("$(jq -r '.id' <<<"$body")")
  else
    echo "$label: HTTP $status, $(jq -r '.detail' <<<"$body")"
  fi
}

RUN="$(date +%H%M%S)"
RELEASES=()
A="$(register "Sample Distributor A ($RUN)" "2026-01-01T00:00:00+09:00" "")"
B="$(register "Sample Distributor B ($RUN)" "2025-01-01T00:00:00+09:00" "2026-01-01T00:00:00+09:00")"
echo "Distributor A: $A"
echo "Distributor B: $B"

deliver "1. album" "$A" album.json
deliver "2. single with the album's ISRC" "$A" single-same-isrc.json
deliver "3. single available from 2027" "$A" single-future.json
deliver "4. single from the expired contract" "$B" single-expired-contract.json
deliver "5. album again" "$A" album.json
deliver "6. single without its second file" "$A" single-missing-file.json missing-02.wav

if (( ${#RELEASES[@]} > 0 )); then
  echo
  echo "The worker and the transcode-worker need a few seconds. Then see each track with:"
  for release in "${RELEASES[@]}"; do
    echo "  curl -s $API/api/v1/releases/$release | jq -c '.tracks[] | {title: .displayTitle, upload: .upload.status, reason: .upload.failureReason, transcode: .upload.transcode.status, playable}'"
  done
fi
