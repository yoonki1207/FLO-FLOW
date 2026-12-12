#!/usr/bin/env bash
# Measures how long the transcoder on AWS takes to take in, check, and transcode a batch of a given
# size: from the moment a distributor's signal file lands in the ingest bucket until every track has
# an outcome.
#
#   API=http://<load balancer> GB=1 samples/ingest/load-test.sh
#
# GB is the batch's size in gigabytes (1, 10, 100, 1000). Each GB is two albums of twelve tracks,
# and each track is four minutes of CD-quality WAV (16-bit, 44.1 kHz, stereo), 42.3 MB, so GB=1 is
# 24 tracks and 1.02 GB. The audio is noise, different in each channel: harder to encode than music,
# so the times are on the slow side.
#
# Needs ffmpeg, curl, jq, uuidgen, terraform, and the AWS CLI signed in as an administrator, against what
# deploy/up.sh set up. Start it a few minutes after deploy/up.sh: the api sets the bucket's event
# settings at its start, and a signal file uploaded in the first minutes after that can be dropped.
#
# Like drop.sh it registers a new distributor with an account of its own and acts as that
# distributor. One track is uploaded from here into the distributor's folder, and S3 copies it into
# every track's place, so even GB=1000 sends 42 MB from this computer. All of that happens before
# the clock starts.
#
# The clock starts when the signal file is uploaded. Every POLL seconds (default 10) the script asks
# the api how far the batch and its tracks are, and prints a line when something changed. It stops
# when every track of the albums the api took in is transcoded, rejected, or failed. It reports
# throughput only if all the requested tracks were transcoded, and exits with an error otherwise.
set -euo pipefail

API="${API:?Set API to the load balancer address deploy/up.sh printed}"
GB="${GB:-1}"
POLL="${POLL:-10}"
HERE="$(cd "$(dirname "$0")" && pwd)"
TRANSCODER="$HERE/../.."
BUCKET="$(terraform -chdir="$TRANSCODER/deploy/terraform" output -raw ingest_bucket)"
REGION="$(terraform -chdir="$TRANSCODER/deploy/terraform" output -raw region)"
TRACKS_PER_ALBUM=12
ALBUMS=$((GB * 2))
TRACKS=$((ALBUMS * TRACKS_PER_ALBUM))
# How many copies S3 makes at once while the batch is built.
COPIES_AT_ONCE=16
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# Runs the AWS CLI as the distributor, as in drop.sh.
aws_as_distributor() {
  env -u AWS_PROFILE -u AWS_SESSION_TOKEN AWS_ACCESS_KEY_ID="$ACCESS_KEY" AWS_SECRET_ACCESS_KEY="$SECRET" \
    aws --region "$REGION" "$@"
}

# Seconds since 1970 for a time as the api writes it, such as 2026-12-12T07:05:26.555736Z.
seconds_of() {
  jq -rn --arg time "$1" '$time | sub("\\.[0-9]+Z$"; "Z") | fromdateiso8601'
}

# release_json <album number>: the release.json of one album, in the format of album.json.
release_json() {
  jq -n --arg batch "$BATCH" --argjson album "$1" --argjson tracks "$TRACKS_PER_ALBUM" '
    (("0000" + ($album | tostring))[-4:]) as $a
    | {
        distributorReleaseId: "LT-\($batch)-\($a)",
        icpn: ("880" + ("0000000000" + ($album | tostring))[-10:]),
        releaseType: "ALBUM",
        displayTitle: "Load test \($batch) album \($a)",
        displayArtistName: "Load Tester",
        labelName: "Load Label",
        genre: "Ballad",
        releaseDate: "2026-03-01",
        originalReleaseDate: null,
        pLine: "℗ 2026 Load Label",
        validityPeriod: {startDateTime: "2026-03-01T18:00:00+09:00", endDateTime: null},
        soundRecordings: [range(1; $tracks + 1) as $t | {
          discNumber: 1,
          sequenceNumber: $t,
          isrc: ("KRLT0" + ("0000000" + (($album * 100 + $t) | tostring))[-7:]),
          displayTitle: "Track \($t)",
          versionTitle: null,
          displayArtistName: "Load Tester",
          parentalWarningType: "NOT_EXPLICIT",
          titleTrack: ($t == 1),
          contributors: [],
          fileName: "\($batch)-a\($a)-t\(("00" + ($t | tostring))[-2:]).wav"
        }]
      }'
}

# The batch as the api lists it, as JSON, or nothing before the api knows it.
batch() {
  curl -sS "$API/api/v1/ingest-batches" |
    jq -c --arg distributor "$DISTRIBUTOR" --arg batch "$BATCH" \
      '.[] | select(.distributorId == $distributor and .batchId == $batch)'
}

# This batch's tracks as counts: "<stored> <ready> <rejected> <transcoded> <transcode failed>".
# Every file name starts with the batch id, which is how they are told from other uploads.
tracks() {
  curl -sS "$API/api/v1/uploads" | jq -r --arg prefix "$BATCH-" '
    [.[] | select(.filename | startswith($prefix))]
    | [length,
       (map(select(.status == "READY")) | length),
       (map(select(.status == "REJECTED" or .status == "FAILED")) | length),
       (map(select(.transcode.status == "SUCCEEDED")) | length),
       (map(select(.transcode.status == "FAILED")) | length)]
    | join(" ")'
}

echo "== Batch of $GB GB: $ALBUMS albums, $TRACKS tracks"

# Concurrent runs need distinct distributor names and file name prefixes in the shared uploads list.
BATCH="$(uuidgen)"
DISTRIBUTOR="$(jq -n --arg name "Load Test $GB GB ($BATCH)" \
    '{name: $name, contractStartsAt: "2026-01-01T00:00:00+09:00", contractEndsAt: null}' |
  curl -sS --fail-with-body -H 'Content-Type: application/json' -d @- "$API/api/v1/distributors" |
  jq -r '.id')"
# Read straight into variables, so the key is never printed.
read -r ACCESS_KEY SECRET < <("$TRANSCODER/scripts/add-distributor-account-aws.sh" "$DISTRIBUTOR" 2>/dev/null)
# A new IAM key takes a few seconds before AWS accepts it everywhere.
for attempt in $(seq 1 30); do
  aws_as_distributor s3api list-objects-v2 --bucket "$BUCKET" --prefix "$DISTRIBUTOR/" --max-items 1 \
    >/dev/null 2>&1 && break
  sleep 2
done
echo "Distributor: $DISTRIBUTOR"
echo "Batch:       $BUCKET/$DISTRIBUTOR/$BATCH/"

# Two noise sources, one per channel.
ffmpeg -nostdin -v error -y \
  -filter_complex "anoisesrc=r=44100:a=0.3:seed=1[l];anoisesrc=r=44100:a=0.3:seed=2[r];[l][r]amerge=inputs=2" \
  -t 240 -c:a pcm_s16le "$WORK/track.wav"
SOURCE="$DISTRIBUTOR/source/track.wav"
aws_as_distributor s3 cp --only-show-errors "$WORK/track.wav" "s3://$BUCKET/$SOURCE"

FOLDERS=()
for album in $(seq 1 "$ALBUMS"); do
  folder="$(printf 'a%04d' "$album")"
  FOLDERS+=("$folder")
  release_json "$album" >"$WORK/release.json"
  aws_as_distributor s3 cp --only-show-errors "$WORK/release.json" "s3://$BUCKET/$DISTRIBUTOR/$BATCH/$folder/release.json"
  jq -r --arg prefix "$DISTRIBUTOR/$BATCH/$folder/resources/" '.soundRecordings[] | $prefix + .fileName' \
    "$WORK/release.json" >>"$WORK/keys"
done
# Each copy is made inside S3 from the one uploaded track. xargs runs several at once.
# --copy-props none: by default the CLI also reads the source's tags to copy them, which the
# distributor's account may not do (s3:GetObjectTagging). The track has no tags.
export -f aws_as_distributor
export ACCESS_KEY SECRET REGION BUCKET SOURCE
xargs -P "$COPIES_AT_ONCE" -I{} bash -c \
  'aws_as_distributor s3 cp --only-show-errors --copy-props none "s3://$BUCKET/$SOURCE" "s3://$BUCKET/$1"' _ {} \
  <"$WORK/keys"
echo "Uploaded $ALBUMS release folders with $(wc -l <"$WORK/keys" | tr -d ' ') tracks"

jq -n '{releases: $ARGS.positional}' --args "${FOLDERS[@]}" >"$WORK/BatchComplete.json"
aws_as_distributor s3 cp --only-show-errors "$WORK/BatchComplete.json" "s3://$BUCKET/$DISTRIBUTOR/$BATCH/BatchComplete.json"
START="$(date +%s)"
echo "== Signal file uploaded at $(date -u +%H:%M:%S) UTC; the clock starts"

last=""
checked_at=""
while true; do
  sleep "$POLL"
  now="$(date +%s)"
  info="$(batch)"
  if [[ -z "$info" ]]; then
    state="batch not seen yet"
  else
    state="$(jq -r '"batch \(.status): \(.accepted) accepted, \(.rejected) rejected, \(.failed) failed, \(.pending) pending"' <<<"$info")"
    read -r stored ready rejected transcoded failed <<<"$(tracks)"
    state="$state | tracks: $stored stored, $ready ready, $rejected rejected, $transcoded transcoded, $failed failed"
  fi
  if [[ "$state" != "$last" ]]; then
    printf '+%6ds  %s\n' "$((now - START))" "$state"
    last="$state"
  fi
  [[ -z "$info" ]] && continue

  status="$(jq -r '.status' <<<"$info")"
  # A refused signal file: nothing more will happen.
  if [[ "$status" == REJECTED ]]; then
    echo "The api refused the batch: $(jq -r '.reason' <<<"$info")" >&2
    exit 1
  fi
  [[ "$status" == DONE ]] || continue
  expected=$(($(jq -r '.accepted' <<<"$info") * TRACKS_PER_ALBUM))
  if [[ -z "$checked_at" && $((ready + rejected)) -eq "$expected" ]]; then
    checked_at="$now"
  fi
  if [[ $((transcoded + failed + rejected)) -eq "$expected" ]]; then
    break
  fi
done

if (( transcoded != TRACKS )); then
  echo "Only $transcoded of $TRACKS tracks were transcoded. Skipping throughput for this incomplete batch." >&2
  exit 1
fi

echo "== Result (times after the signal file; the last two are to within $POLL seconds)"
detected="$(seconds_of "$(jq -r '.detectedAt' <<<"$info")")"
taken_in="$(seconds_of "$(jq -r '.finishedAt' <<<"$info")")"
total=$((now - START))
printf 'The api saw the signal file:       +%ds\n' "$((detected - START))"
printf 'Every album was copied in:         +%ds\n' "$((taken_in - START))"
printf 'Every track was checked:           +%ds\n' "$((checked_at - START))"
printf 'Every track was transcoded:        +%ds (%dm %ds)\n' "$total" "$((total / 60))" "$((total % 60))"
printf 'Tracks: %d transcoded, %d rejected, %d failed\n' "$transcoded" "$rejected" "$failed"
awk -v gb="$GB" -v tracks="$transcoded" -v seconds="$total" 'BEGIN {
  printf "Per GB: %.1f minutes. Per track: %.1f seconds. Throughput: %.2f GB per hour\n",
    seconds / 60 / gb, seconds / tracks, gb * 3600 / seconds }'
