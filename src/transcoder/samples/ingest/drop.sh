#!/usr/bin/env bash
# Uploads a sample batch to the ingest bucket the way a distributor does, to see the ingest of
# uploaded batches work end to end. deliver.sh next to it does the same for deliveries over HTTP.
#
#   samples/ingest/drop.sh                              the api at http://localhost:8080
#   API=http://localhost:9090 samples/ingest/drop.sh    an api somewhere else
#
# Needs ffmpeg, curl, jq, openssl, and docker. Start the infrastructure and the three apps first;
# without the worker and the transcode-worker the batch is taken in but no track becomes playable.
#
# It registers a distributor, gives it a storage account (scripts/add-distributor-account.sh),
# and from then on acts as that distributor, with that account:
#
#   1. Uploads a batch of two release folders, and the signal file last:
#        album/            album.json and its three audio files
#        one-file-short/   single-missing-file.json without its second audio file
#   2. Tries to upload into another distributor's folder. The storage refuses.
#   3. Waits until the api has finished the batch, and prints the result file the api wrote into
#      the batch's folder: album ACCEPTED, one-file-short REJECTED with the missing file's name.
#   4. Uploads the missing file and then the signal file again, waits, and prints the result file
#      again: both ACCEPTED. The album was not taken in a second time.
#
# The files go through the mc client inside the MinIO container, so nothing else has to be
# installed. Each run registers a new distributor and names the batch by the time, so it can be
# repeated. The audio is made in a temporary folder that is removed at the end.
set -euo pipefail

API="${API:-http://localhost:8080}"
BUCKET="${S3_INGEST_BUCKET:-ingest}"
HERE="$(cd "$(dirname "$0")" && pwd)"
TRANSCODER="$HERE/../.."
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# Makes a 3-second tone under the given file name, as in deliver.sh: WAV or FLAC by the
# extension, and ADPCM audio, which the worker rejects, for a name with "adpcm" in it.
make_audio() {
  if [[ "$1" == *adpcm* ]]; then
    ffmpeg -nostdin -v error -y -f lavfi -i "sine=frequency=440:duration=3" -c:a adpcm_ms "$WORK/$1"
  else
    ffmpeg -nostdin -v error -y -f lavfi -i "sine=frequency=440:duration=3" "$WORK/$1"
  fi
}

# Runs mc inside the MinIO container as the distributor: MC_HOST_dist makes "dist" a name for
# the storage that signs in with the distributor's own keys, not with the root account.
mc_as_distributor() {
  docker compose -f "$TRANSCODER/compose.yaml" exec -T \
      -e "MC_HOST_dist=http://$DISTRIBUTOR:$SECRET@localhost:9000" minio mc "$@"
}

# upload <local file> <key below the batch's folder>
upload() {
  mc_as_distributor pipe "dist/$BUCKET/$DISTRIBUTOR/$BATCH/$2" <"$1" >/dev/null
}

# upload_release <folder> <metadata file> [file name to leave out]
# Uploads the metadata file as the folder's release.json and one audio file per fileName in it.
upload_release() {
  local folder="$1" metadata="$HERE/$2" left_out="${3:-}"
  upload "$metadata" "$folder/release.json"
  local name
  while IFS= read -r name; do
    if [[ "$name" != "$left_out" ]]; then
      make_audio "$name"
      upload "$WORK/$name" "$folder/resources/$name"
    fi
  done < <(jq -r '.soundRecordings[].fileName' "$metadata")
}

# The batch as the api lists it: "<status> <accepted> <rejected>", or nothing before it is known.
batch_state() {
  curl -sS "$API/api/v1/ingest-batches" |
    jq -r --arg distributor "$DISTRIBUTOR" --arg batch "$BATCH" \
      '.[] | select(.distributorId == $distributor and .batchId == $batch) | "\(.status) \(.accepted) \(.rejected)"'
}

# wait_for <state>: waits up to a minute for the batch to be in that state, then prints its result file.
wait_for() {
  local attempt
  for attempt in $(seq 1 60); do
    if [[ "$(batch_state)" == "$1" ]]; then
      mc_as_distributor cat "dist/$BUCKET/$DISTRIBUTOR/$BATCH/Ack.json" |
        jq -r '.releases[] | "     \(.folder): \(.status)\(if .reason then ", " + .reason else "" end)"'
      return
    fi
    sleep 1
  done
  echo "The batch is not \"$1\" after a minute; the api lists it as \"$(batch_state)\"." >&2
  exit 1
}

DISTRIBUTOR="$(jq -n --arg name "Sample Distributor S3 ($(date +%H%M%S))" \
    '{name: $name, contractStartsAt: "2026-01-01T00:00:00+09:00", contractEndsAt: null}' |
  curl -sS --fail-with-body -H 'Content-Type: application/json' -d @- "$API/api/v1/distributors" |
  jq -r '.id')"
SECRET="$("$TRANSCODER/scripts/add-distributor-account.sh" "$DISTRIBUTOR" 2>/dev/null)"
BATCH="$(date +%Y%m%d%H%M%S)"
echo "Distributor: $DISTRIBUTOR"
echo "Batch:       $BUCKET/$DISTRIBUTOR/$BATCH/"

upload_release album album.json
upload_release one-file-short single-missing-file.json missing-02.wav
jq -n '{releases: ["album", "one-file-short"]}' >"$WORK/BatchComplete.json"
upload "$WORK/BatchComplete.json" BatchComplete.json
echo "1. Uploaded two release folders and the signal file"

OTHER="00000000-0000-4000-8000-000000000000"
if mc_as_distributor pipe "dist/$BUCKET/$OTHER/$BATCH/BatchComplete.json" \
    <"$WORK/BatchComplete.json" >/dev/null 2>&1; then
  echo "2. The upload into another distributor's folder was NOT refused" >&2
  exit 1
fi
echo "2. The storage refused an upload into another distributor's folder"

echo "3. The api finished the batch:"
wait_for "DONE 1 1"

make_audio missing-02.wav
upload "$WORK/missing-02.wav" one-file-short/resources/missing-02.wav
upload "$WORK/BatchComplete.json" BatchComplete.json
echo "4. After the missing file and the signal file were uploaded again:"
wait_for "DONE 2 0"

echo
echo "The batch on the admin screen (cd src/frontend && npm run dev): http://localhost:5173/ingest-batches"
echo "The worker and the transcode-worker need a few seconds. Then see each track of the album with:"
ALBUM="$(curl -sS "$API/api/v1/ingest-batches" |
  jq -r --arg distributor "$DISTRIBUTOR" --arg batch "$BATCH" \
    '.[] | select(.distributorId == $distributor and .batchId == $batch) | .id' |
  xargs -I{} curl -sS "$API/api/v1/ingest-batches/{}" |
  jq -r '.releases[] | select(.folder == "album") | .releaseId')"
echo "  curl -s $API/api/v1/releases/$ALBUM | jq -c '.tracks[] | {title: .displayTitle, upload: .upload.status, reason: .upload.failureReason, transcode: .upload.transcode.status, playable}'"
