# transcoder

음원은 HLS로, 앨범 커버는 WebP로 변환해 S3에 저장하는 파이프라인이다. 개별 음원 업로드와 유통사의 앨범 전달(HTTP 요청 또는 S3 배치)을 지원한다. 재생 가능한 음원은 API를 통해 HLS로 스트리밍한다.

Java 21, Spring Boot 4.2, RabbitMQ 4, MySQL 8.4, MinIO(S3), FFmpeg, cwebp, Prometheus, Grafana. AWS 배포: EKS Auto Mode, RDS, S3, SQS, ECR, Terraform

## 구조

```
client → api → S3        원본 저장
             → MySQL     업로드 행, outbox
             → RabbitMQ  검증 요청 → worker (S3에서 읽어 ffprobe로 검사)
api ← RabbitMQ ← worker  검증 결과
api → RabbitMQ  변환 요청 (통과한 업로드) → transcode-worker (S3에서 읽어 HLS로 변환해 S3에 저장)
api ← RabbitMQ ← transcode-worker  변환 결과 (실패는 DLQ로)
api → RabbitMQ  cover.requests → worker (원본 검사 → FFmpeg 방향 보정 → cwebp로 두 크기 변환 → S3)
api ← RabbitMQ  cover.results  ← worker
player → api → MySQL               최신 변환 상태와 재생 가능 기간 확인
player ← api ← S3                  HLS 재생목록과 음원 조각

유통사 → S3 (ingest 버킷)           배치를 직접 올린다. 음원은 api를 거치지 않는다
api ← RabbitMQ ← S3                 배치의 신호 파일이 올라왔다는 버킷 알림
api → RabbitMQ → api                앨범 하나를 받아들이라는 요청 (자기 큐로 보내 자기 리스너가 처리)
api → S3                            음원과 커버를 S3 안에서 복사하고 접수 결과 Ack.json 쓰기
```

- `api` (8080): HTTP API. MySQL은 api만 읽고 쓴다.
- `worker` (8081)는 ffprobe로 음원을 검사하고 별도의 큐에서 커버를 받아 FFmpeg와 cwebp로 변환한다. DB에 접근하지 않는다.
- `transcode-worker` (8082): 큐에서 받은 변환 요청대로 원본을 FFmpeg로 AAC(64/128/256kbps) HLS로 변환해 S3에 저장한다. DB에 접근하지 않는다.
- `common`: 큐 이름과 메시지 타입.

## 구현 상태

- [x] 업로드 (WAV, FLAC, 1GB 이하)
- [x] worker 검증 (ffprobe)
- [x] 장애 대응 (outbox, DLQ, PENDING 재요청과 마감 시간)
- [x] 정리 작업 (거부된 원본, 주인 없는 원본, 보낸 outbox 행)
- [x] AAC 변환 (64/128/256kbps)과 HLS 세그먼트, S3 저장 (transcode-worker)
- [x] 변환 결과 기록과 조회 (api)
- [x] HLS 재생 API (재생목록, 초기화 파일, 음원 조각)
- [x] 유통사의 앨범 전달 수신 (앨범 정보 JSON + 곡별 음원을 요청 하나로)과 곡별 재생 가능 여부 조회
- [x] 앨범별 선택 커버 1장 처리, WebP 조회 및 백오피스 앨범 상세 화면
- [x] 유통사가 S3에 올린 배치 수신 (버킷 알림, S3 안에서 복사, 결과 파일, 유통사별 계정, 30일 뒤 자동 삭제)
- [x] 지표 수집과 대시보드 (Prometheus, Grafana)
- [x] AWS 배포 (EKS, Terraform). 지표 수집은 아직 로컬에만 있다

## 실행

Java 21과 Docker가 필요하다. `ffmpeg`, `ffprobe`, `cwebp`를 PATH에 설치한다. macOS에서는 `brew install ffmpeg webp`로 설치할 수 있다.

이 폴더에서 실행한다.

```sh
docker compose up -d --wait
./gradlew :api:bootRun      # 터미널 1
./gradlew :worker:bootRun   # 터미널 2
./gradlew :transcode-worker:bootRun   # 터미널 3
```

업로드와 조회:

```sh
ffmpeg -f lavfi -i sine=duration=3 sample.wav   # 시험용 파일
curl -F file=@sample.wav localhost:8080/api/v1/uploads
curl localhost:8080/api/v1/uploads
curl localhost:8080/api/v1/uploads/<id>
```

상태: `PENDING` → `READY`(통과) / `REJECTED`(파일 문제) / `FAILED`(시스템 문제)

변환 상태(`transcode.status`, `READY`가 된 업로드부터): `QUEUED` → `SUCCEEDED`(`transcode.masterPlaylistKey`에 master 플레이리스트 위치) / `FAILED`. `FAILED`도 나중에 `SUCCEEDED`로 바뀔 수 있다. 같은 요청이 두 번 전달되어 한 번은 포기하고 다른 한 번은 파일을 모두 저장한 경우다.

**HLS 재생**

업로드 목록과 상세 조회 응답의 `playable`은 조회 시점에 재생할 수 있는지를 나타낸다. 개별 업로드는 최신 변환 작업이 성공하면 재생할 수 있다. 앨범 수록곡은 앨범 공개 기간과 유통사 계약 기간에도 포함되어야 한다.

플레이어에 `GET /api/v1/uploads/{id}/playback/master.m3u8`의 URL을 넘긴다. 개별 업로드는 업로드 응답의 `id`를, 앨범 수록곡은 앨범 조회 응답의 `tracks[].upload.id`를 쓴다.

```sh
base="http://localhost:8080/api/v1/uploads/<업로드 ID>/playback"
curl -f "$base/master.m3u8"
ffmpeg -v error -xerror -i "$base/master.m3u8" -map 0:a:0 -f null -
```

플레이어는 재생목록의 상대 경로를 따라 음질별 재생목록(예를 들어 `128k/index.m3u8`), 초기화 파일(`128k/init_1.mp4`), 음원 조각(`128k/segment_000.m4s`)을 요청한다. API가 비공개 버킷에서 파일을 읽어 전달한다. 각 요청에서 최신 변환 상태를 확인하고, 앨범 수록곡은 `tracks[].playable`과 같은 공개 기간 및 유통사 계약 조건을 적용한다.

| HTTP 상태 | 의미 |
|---|---|
| 200 / 206 | 파일 전체 또는 `Range`로 요청한 바이트 구간 |
| 403 | 앨범 공개 기간 또는 유통사 계약 기간 밖 |
| 404 | 업로드 또는 HLS 파일이 없음 |
| 409 | 최신 변환 작업이 없거나 아직 성공하지 않음 |
| 502 | 저장소에서 파일을 읽는 중 오류 발생 |

앨범 전달 (유통사가 앨범 1장을 요청 하나로 보낸다):

```sh
samples/ingest/deliver.sh   # 견본 유통사 2곳을 등록하고 견본 전달 6건을 보낸다
curl localhost:8080/api/v1/releases/<id>
```

직접 보낼 때는 유통사를 등록하고, 받은 id로 앨범 정보(`metadata` 조각)와 음원, 선택한 커버(각각 `files` 조각)를 함께 보낸다. `metadata` 조각에는 `type=application/json`을 붙여야 한다. 형식은 [album.json](samples/ingest/album.json)을 참고한다.

```sh
curl -H 'Content-Type: application/json' \
  -d '{"name": "유통사A", "contractStartsAt": "2026-01-01T00:00:00+09:00"}' \
  localhost:8080/api/v1/distributors
curl -F 'metadata=@release.json;type=application/json' -F files=@01.wav -F files=@02.flac \
  localhost:8080/api/v1/distributors/<유통사 id>/releases
```

곡마다 위 업로드와 같은 검증과 변환을 거친다. 앨범을 조회하는 시점이 공개 기간(`validityPeriod`)과 유통사 계약 기간 안이고 곡의 최신 변환이 `SUCCEEDED`일 때 `tracks[].playable`이 `true`다.

### 앨범 커버

앨범 정보에 `"coverFileName": "cover.png"`를 추가한다. HTTP는 위 명령에 `-F files=@cover.png`를 추가하고, S3 배치는 앨범 폴더의 `resources/cover.png`에 올린다. 커버가 없으면 필드와 파일을 모두 생략한다.

| 단계 | 정책과 결과 |
| --- | --- |
| 접수 | 파일 이름은 음원과 중복할 수 없다. 누락, 중복, 미지정 파일, 빈 파일, 10 MiB 초과 또는 지원하지 않는 확장자는 HTTP 400 또는 해당 폴더 `REJECTED`로 처리한다. |
| 저장 | 커버 원본은 `covers/originals/{coverId}.jpg` 또는 `.png`에 저장한다. 앨범과 커버 행, 음원 및 커버의 outbox 요청은 하나의 트랜잭션에 기록한다. 행 없이 남은 원본은 기본 7일의 유예 기간 후 정리한다. |
| 검사 | 워커는 JPEG(`.jpg`, `.jpeg`)와 PNG(`.png`)의 실제 형식, 정사각형 여부 및 최대 4096×4096 픽셀을 검사한다. 손상된 파일이나 규격 위반은 커버만 `REJECTED`가 된다. |
| 방향 보정 | cwebp가 원본을 끝까지 읽을 수 있는지 먼저 확인한다. FFmpeg가 EXIF 방향에 따라 회전과 반전을 적용해 한 변이 최대 500px인 임시 PNG를 만든다. 작은 원본은 확대하지 않는다. |
| 변환 | cwebp가 임시 PNG에서 메타데이터를 제거하고 품질 85로 한 변이 최대 150px, 500px인 WebP 두 개를 만든다. `covers/processed/{coverId}/{size}.webp`에 두 장이 모두 저장되면 `SUCCEEDED`를 보낸다. |
| 복구 | 워커 오류는 1·2·4·8·16초 간격으로 재시도한다. 모두 실패하면 API가 `cover.requests.dlq`에서 요청을 받아 `FAILED`로 기록한다. 재전달된 요청은 같은 키에 쓰고, API는 `PENDING` 상태만 변경한다. |
| 시간 초과 | 결과 저장이 반복해서 실패하면 메시지가 `cover.results.dlq`에 남는다. API는 기본 1분마다 접수 후 30분을 넘긴 `PENDING` 커버를 `FAILED`로 바꾼다. 기준은 `cover.pending.deadline`으로 조정한다. |
| 정리 | 중간에 저장된 WebP는 처리 중이거나 성공한 커버에 속하면 보존한다. 실패나 거절로 남은 WebP와 주인 없는 파일은 저장 후 기본 7일이 지나면 정리한다. |

`GET /api/v1/releases/{id}`는 `distributorName`과 `cover`를 포함한다. 커버가 없는 앨범은 `cover: null`이다. 처리 중이면 `status`가 `PENDING`이고 성공 후에만 `thumbnailUrl`과 `mediumUrl`이 생긴다. 거절이나 실패 사유는 `failureReason`으로 확인한다.

`GET /api/v1/releases/{id}/cover?size=150`과 `?size=500`은 API가 비공개 버킷에서 읽은 WebP를 반환한다. 다른 크기는 400, 제공할 커버가 없으면 404다. 원본 다운로드와 별도 인증은 제공하지 않는다.

백오피스의 `/releases/{id}`에서 아티스트와 커버, 발매 정보, 수록곡, 권리 기간을 확인한다. 접수가 끝난 배치도 변환은 진행 중일 수 있어 상세 화면은 처리할 항목이 남아 있는 동안 3초마다 갱신한다. 곡을 펼치면 크레딧과 원본 업로드 상세 링크가 나온다.

### 배치 전달

```sh
samples/ingest/drop.sh   # 견본 유통사를 등록하고 계정을 만든 뒤, 그 계정으로 견본 배치를 올린다
curl localhost:8080/api/v1/ingest-batches
curl localhost:8080/api/v1/ingest-batches/<id>
```

유통사는 `ingest` 버킷의 자기 폴더(`<유통사 id>/`) 아래에 배치 폴더를 만들어 올린다. 앨범 폴더의 `release.json`은 HTTP 전달의 `metadata` 조각과 같은 JSON이다.

```
<유통사 id>/<배치 id>/
├── <앨범 폴더>/release.json
├── <앨범 폴더>/resources/<release.json의 fileName이 가리키는 음원>
├── <앨범 폴더>/resources/<선택 항목인 coverFileName이 가리키는 커버>
├── BatchComplete.json    맨 마지막에 올린다: {"releases": ["<앨범 폴더>", ...]}
└── Ack.json              api가 쓴다: 앨범 폴더별 ACCEPTED / REJECTED / FAILED 와 이유
```

- api는 `BatchComplete.json`이 올라와야 배치를 처리한다. MinIO가 그 파일이 생긴 것을 RabbitMQ로 알린다.
- MinIO가 음원은 `transcoder` 버킷의 `originals/`로, 커버는 `covers/originals/`로 복사한다. 그다음 검증, 변환, 조회는 HTTP 전달과 같다.
- API는 파일 목록에서 받은 ETag를 음원 헤더 조회와 음원·커버 복사 조건으로 사용한다. 그사이 파일이 바뀌어 조건이 맞지 않으면 해당 앨범 폴더의 목록부터 다시 조회해 검증한다.
- `Ack.json`은 접수 결과만 담는다. `REJECTED`는 유통사가 고칠 것(파일 없음, JSON 오류, 이미 보낸 앨범), `FAILED`는 서버 쪽 장애다.
- `BatchComplete.json`을 다시 올리면 `ACCEPTED`가 아닌 앨범 폴더를 모두 다시 처리한다. 빠진 파일을 채웠을 때도, 장애로 멈췄을 때도 이렇게 한다. 이미 등록된 배치는 앨범 목록을 다시 읽지 않는다.
- `ingest` 버킷의 파일은 올라온 지 30일 뒤 MinIO가 지운다(`ingest.retention-days`).

유통사 계정은 유통사를 등록한 뒤 스크립트로 만든다. 접근 키는 유통사 id이고, 비밀 키는 한 번 출력된다. 이 계정은 자기 폴더에 올리고 읽는 것만 할 수 있다.

```sh
scripts/add-distributor-account.sh <유통사 id>
```

관리 화면: RabbitMQ `localhost:15672`, MinIO `localhost:9001`, Grafana `localhost:3001`(transcoder 대시보드), Prometheus `localhost:9091`. 계정은 `env.example`에 있다.

Prometheus는 15초마다 앱 3개의 `/actuator/prometheus`와 RabbitMQ의 큐별 지표를 읽는다. 앱이 꺼져 있으면 `localhost:9091/targets`에서 그 앱이 DOWN으로 보인다.

중지: `docker compose down`. 데이터까지 지우려면 `-v`를 붙인다. MySQL, MinIO, RabbitMQ, Prometheus, Grafana의 데이터가 모두 지워진다. MySQL만 비우면 api가 MinIO에 저장된 지 7일이 지난 원본을 주인 없는 파일로 보고 지운다.

## AWS(EKS)에 올리기

```
인터넷 → ALB ─ /api → api ─→ RDS (MySQL 8.4)
             └ /    → frontend (nginx)
api, worker, transcode-worker ↔ RabbitMQ (클러스터 안, EBS 디스크)
api, worker, transcode-worker → S3 (media 버킷: originals/, hls/)
유통사 → S3 (ingest 버킷) → SQS → api
```

- EKS Auto Mode 클러스터 하나에 앱 4개와 RabbitMQ가 돈다. 노드는 Graviton(arm64)이다.
- 로컬의 MinIO 대신 S3를 쓴다. S3는 RabbitMQ로 버킷 알림을 보내지 못해서 SQS로 보내고, api의 `IngestBucketEventSqsListener`가 받는다.
- 앱은 S3·SQS 접근에 고정 키를 쓰지 않는다. 앱마다 IAM 역할이 있고 EKS Pod Identity가 파드에 임시 자격 증명을 준다(`deploy/terraform/iam.tf`).
- ALB와 클러스터 API는 `up.sh`를 실행한 컴퓨터의 IP에서만 접근할 수 있다. api에 로그인이 없어서다.
- transcode-worker 개수는 KEDA가 정한다(`deploy/k8s/autoscaling.yaml`). RabbitMQ의 `transcode.requests` 큐에 있는 작업(기다리는 것과 변환 중인 것) 하나에 1개씩, 최소 1개에서 최대 8개까지 띄운다. transcode-worker 하나가 CPU 코어 하나를 예약하므로 Karpenter가 그만큼 노드를 더 띄우고, 큐가 빈 뒤 약 5분이 지나면 1개로 줄이고 빈 노드를 내린다. `kubectl scale`로 바꾼 개수는 KEDA가 곧 되돌린다. 개수를 고정하려면 `minReplicaCount`와 `maxReplicaCount`를 같은 값으로 둔다.

AWS CLI(`aws login`으로 로그인), Terraform 1.15 이상, Docker, kubectl, envsubst, curl, jq가 필요하다.

**기존 배포를 갱신할 때** Terraform이 S3 버킷을 관리하던 배포라면 `up.sh`와 `down.sh`가 변경 전에 멈춘다. 원래 배포한 폴더에서 `deploy/up.sh --migrate-buckets`를 한 번 실행한다. 배포 이름과 리전을 바꿨다면 기존과 같은 `-var` 또는 `-var-file` 옵션을 뒤에 붙인다. Terraform 계획에서 두 버킷이 삭제 없이 관리 대상에서 빠지는지 확인한다. 이 명령은 기존 버킷 이름과 파일을 유지하고 앱도 다시 배포한다.

```sh
deploy/up.sh                      # 자원 만들기·이미지 빌드와 push·배포. 끝에 접속 주소를 출력한다
KUBECONFIG=deploy/kubeconfig kubectl -n transcoder get pods
API=http://<ALB 주소> samples/ingest/deliver.sh
STORAGE=aws API=http://<ALB 주소> samples/ingest/drop.sh
deploy/down.sh                    # S3 버킷 두 개와 DB 스냅샷만 남기고 전부 지운다
```

- 자원이 있는 동안 시간당 요금이 나온다(EKS 클러스터, 노드, RDS, NAT 게이트웨이, ALB). 다 쓰면 `deploy/down.sh`로 지운다.
- 새 배포에서는 `up.sh`가 S3 버킷 두 개(`transcoder-media-<계정 번호>`, `transcoder-ingest-<계정 번호>`)를 없을 때만 만든다. 이전한 버킷은 이름 끝의 임의 문자열을 유지한다. `down.sh`를 실행한 뒤에도 파일 저장 요금이 계속 나온다.
- `down.sh`는 앱을 멈춘 뒤 RDS 스냅샷에 `ManagedBy=flo-flow-deploy`와 버킷 이름의 끝부분(`BucketSuffix`)을 기록한다. 새 스냅샷을 확인한 뒤 같은 DB와 버킷에 대해 이 스크립트가 만든 예전 스냅샷만 정리한다. 다음 `up.sh`는 가장 최근 백업에서 DB를 복원하고 같은 버킷을 연결한다. RabbitMQ 메시지는 사라지므로 업로드와 변환이 모두 끝난 뒤에 `down.sh`를 실행한다.
- 원본 버킷에 파일이 있는데 자동 복원할 백업이 없으면 빈 DB로 시작하지 않고 멈춘다. 이전 버전에서 만든 태그 없는 백업은 해당 버킷과 짝이 맞는지 확인한 뒤 `deploy/up.sh -var=db_snapshot=<스냅샷 ID>`로 직접 지정한다. 수동 백업은 자동 정리 대상에서 제외된다.
- 파드 수가 줄어들 때 transcode-worker는 새 요청을 받지 않고 현재 작업을 최대 15분간 기다린다. Spring의 종료 단계 제한은 16분, Kubernetes의 종료 유예 시간은 17분이다. 제한을 넘기거나 강제로 종료되면 다른 워커가 작업을 다시 처리할 수 있다.
- 노드에서 S3로 가는 요청은 NAT 게이트웨이가 아니라 S3 게이트웨이 엔드포인트(무료)로 간다(`deploy/terraform/network.tf`). NAT 게이트웨이는 지나가는 데이터 GB당 요금을 받는다.
- `deploy/down.sh`는 무엇을 지울지 보여 주고, 아무것도 지우기 전에 한 번 묻는다. `-auto-approve`를 주면 묻지 않는다.
- 비밀번호(RDS, RabbitMQ)는 Terraform이 만들어 클러스터의 Secret에 바로 넣는다. `deploy/terraform/terraform.tfstate`에도 들어 있으므로 이 파일은 git에 넣지 않는다.
- 그래서 Terraform이 만든 자원의 기록(`terraform.tfstate`)은 `up.sh`를 실행한 폴더에만 있다. `down.sh`는 그 폴더에서 실행하고, 그 폴더(worktree)를 지우기 전에 실행한다. 기록이 없으면 `down.sh`는 아무것도 지우지 않고 멈추고, 자원은 AWS 콘솔에서 손으로 지워야 한다.
- IP가 바뀌면 `deploy/up.sh`를 다시 실행한다. 바뀐 IP로 허용 목록을 고친다.
- 유통사 계정은 IAM 사용자다: `scripts/add-distributor-account-aws.sh <유통사 id>`. 접근 키와 비밀 키가 한 줄로 한 번 출력된다. `deploy/down.sh`가 지운다.

### AWS 부하 테스트

버킷 알림 설정이 반영되도록 배포 후 몇 분 기다린 다음 `API=http://<ALB 주소> GB=1 samples/ingest/load-test.sh`를 실행한다. FFmpeg와 `uuidgen`이 필요하다. `GB`는 1, 10, 100, 1000 중에서 선택한다. 실행마다 고유한 ID를 사용하므로 동시에 실행해도 배치를 구분할 수 있다. 요청한 곡이 모두 변환됐을 때만 처리량을 출력한다. 일부라도 실패하면 성공한 곡 수를 출력하고 종료 코드 1을 반환한다.

## 테스트

`deploy/test-persistence.sh`와 `samples/ingest/test-load-test.sh`는 AWS와 API 응답을 모의해 로컬에서 배포 및 부하 테스트 스크립트를 검증한다.

```sh
./gradlew build
```

Testcontainers를 쓰므로 Docker가 켜져 있어야 한다.

### 고아 원본 정리 테스트 환경

빈 버킷과 DB 스키마가 준비된 상태에서 API를 시작하는 수동 테스트에 쓴다. `src/transcoder`에서 실행한다.

```sh
./scripts/init-orphan-cleanup-test.sh ./gradlew :api:bootRun --args='--server.address=127.0.0.1 --server.port=0'
```

호출할 때마다 새 MinIO 버킷(`transcoder-test`), MySQL DB(`transcoder_test`), RabbitMQ를 만든다. 프로젝트의 Flyway 마이그레이션을 모두 적용한 다음 지정한 명령을 테스트 전용 접속 정보로 실행한다. 위 예시에서 API 포트는 시작 로그의 `Tomcat started on port`에서 확인한다. API 대신 `bash`를 지정하면 같은 환경에서 직접 테스트할 수 있다. 명령이 끝나거나 Ctrl+C로 중지하면 이번 실행의 컨테이너와 볼륨을 정리한다.
