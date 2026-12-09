#!/usr/bin/env bash
set -euo pipefail

usage() {
    echo "Usage: ${0##*/} COMMAND [ARG ...]"
    echo "Run COMMAND with a fresh test bucket, migrated database and RabbitMQ, then remove them."
}

if [[ ${1:-} == --help ]]; then
    usage
    exit 0
elif (( $# == 0 )); then
    usage >&2
    exit 2
fi

script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
run_id=$(uuidgen | tr '[:upper:]' '[:lower:]')
project="floflow-orphan-test-$run_id"
compose() {
    docker compose --env-file /dev/null -p "$project" -f "$script_dir/orphan-cleanup-test.compose.yaml" "$@"
}

trap 'compose down --volumes' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

compose up -d --wait mysql minio rabbitmq
compose exec -T minio mc mb fixture/transcoder-test
compose run --rm --no-deps flyway migrate

db_address=$(compose port mysql 3306)
s3_address=$(compose port minio 9000)
rabbit_address=$(compose port rabbitmq 5672)
export DB_URL="jdbc:mysql://$db_address/transcoder_test" DB_USERNAME=test_user DB_PASSWORD=test-password
export S3_ENDPOINT="http://$s3_address" S3_BUCKET=transcoder-test S3_ACCESS_KEY=test_user S3_SECRET_KEY=test-password
export RABBITMQ_HOST=127.0.0.1 RABBITMQ_PORT="${rabbit_address##*:}" RABBITMQ_USERNAME=test_user RABBITMQ_PASSWORD=test-password

# Pin Spring's own connection properties too: host Spring overrides otherwise win over application.yaml.
export SPRING_APPLICATION_JSON='{
  "spring": {
    "datasource": {"url":"${DB_URL}","username":"${DB_USERNAME}","password":"${DB_PASSWORD}"},
    "flyway": {"url":"${DB_URL}","user":"${DB_USERNAME}","password":"${DB_PASSWORD}"},
    "rabbitmq": {"addresses":"${RABBITMQ_HOST}:${RABBITMQ_PORT}","username":"${RABBITMQ_USERNAME}","password":"${RABBITMQ_PASSWORD}"}
  },
  "storage": {"s3": {"endpoint":"${S3_ENDPOINT}","bucket":"${S3_BUCKET}","access-key":"${S3_ACCESS_KEY}","secret-key":"${S3_SECRET_KEY}"}}
}'

"$@"
