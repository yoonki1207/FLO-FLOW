# transcoder

오디오 파일을 받아 큐를 거쳐 FFmpeg로 변환하고 S3에 저장하는 파이프라인. 업로드, 검증, HLS 변환과 저장, 변환 결과 기록과 조회, 유통사의 앨범 전달 수신(HTTP 요청, 그리고 유통사가 S3에 직접 올린 배치)까지 구현했다.

Java 21, Spring Boot 4.2, RabbitMQ 4, MySQL 8.4, MinIO(S3), FFmpeg, Prometheus, Grafana. AWS 배포: EKS Auto Mode, RDS, S3, SQS, ECR, Terraform

## 구조

```
client → api → S3        원본 저장
             → MySQL     업로드 행, outbox
             → RabbitMQ  검증 요청 → worker (S3에서 읽어 ffprobe로 검사)
api ← RabbitMQ ← worker  검증 결과
api → RabbitMQ  변환 요청 (통과한 업로드) → transcode-worker (S3에서 읽어 HLS로 변환해 S3에 저장)
api ← RabbitMQ ← transcode-worker  변환 결과 (실패는 DLQ로)

유통사 → S3 (ingest 버킷)           배치를 직접 올린다. 음원은 api를 거치지 않는다
api ← RabbitMQ ← S3                 배치의 신호 파일이 올라왔다는 버킷 알림
api → RabbitMQ → api                앨범 하나를 받아들이라는 요청 (자기 큐로 보내 자기 리스너가 처리)
api → S3                            음원을 originals/로 복사(S3 안에서), 결과 파일 Ack.json 쓰기
```

- `api` (8080): HTTP API. MySQL은 api만 읽고 쓴다.
- `worker` (8081): 큐에서 받은 파일을 FFmpeg 도구로 처리한다. DB에 접근하지 않는다.
- `transcode-worker` (8082): 큐에서 받은 변환 요청대로 원본을 FFmpeg로 AAC(64/128/256kbps) HLS로 변환해 S3에 저장한다. DB에 접근하지 않는다.
- `common`: 큐 이름과 메시지 타입.

## 구현 상태

- [x] 업로드 (WAV, FLAC, 1GB 이하)
- [x] worker 검증 (ffprobe)
- [x] 장애 대응 (outbox, DLQ, PENDING 재요청과 마감 시간)
- [x] 정리 작업 (거부된 원본, 주인 없는 원본, 보낸 outbox 행)
- [x] AAC 변환 (64/128/256kbps)과 HLS 세그먼트, S3 저장 (transcode-worker)
- [x] 변환 결과 기록과 조회 (api)
- [x] 유통사의 앨범 전달 수신 (앨범 정보 JSON + 곡별 음원을 요청 하나로)과 곡별 재생 가능 여부 조회
- [x] 유통사가 S3에 올린 배치 수신 (버킷 알림, S3 안에서 복사, 결과 파일, 유통사별 계정, 30일 뒤 자동 삭제)
- [x] 지표 수집과 대시보드 (Prometheus, Grafana)
- [x] AWS 배포 (EKS, Terraform). 지표 수집은 아직 로컬에만 있다

## 실행

필요: Java 21, Docker, FFmpeg(`ffmpeg`, `ffprobe`가 PATH에 있어야 한다)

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

앨범 전달 (유통사가 앨범 1장을 요청 하나로 보낸다):

```sh
samples/ingest/deliver.sh   # 견본 유통사 2곳을 등록하고 견본 전달 6건을 보낸다
curl localhost:8080/api/v1/releases/<id>
```

직접 보낼 때는 유통사를 등록하고, 받은 id로 앨범 정보(`metadata` 조각)와 음원(`files` 조각)을 함께 보낸다. `metadata` 조각에는 `type=application/json`을 붙여야 한다. 형식은 `samples/ingest/album.json`을 참고한다.

```sh
curl -H 'Content-Type: application/json' \
  -d '{"name": "유통사A", "contractStartsAt": "2026-01-01T00:00:00+09:00"}' \
  localhost:8080/api/v1/distributors
curl -F 'metadata=@release.json;type=application/json' -F files=@01.wav -F files=@02.flac \
  localhost:8080/api/v1/distributors/<유통사 id>/releases
```

곡마다 위 업로드와 같은 검증과 변환을 거친다. `tracks[].playable`은 저장하지 않고 조회할 때 계산한다: 지금이 앨범의 공개 기간(`validityPeriod`) 안이고, 유통사의 계약 기간 안이고, 그 곡의 변환이 `SUCCEEDED`일 때 `true`다.

배치 전달 (유통사가 앨범 여러 장을 S3에 직접 올린다):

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
├── BatchComplete.json    맨 마지막에 올린다: {"releases": ["<앨범 폴더>", ...]}
└── Ack.json              api가 쓴다: 앨범 폴더별 ACCEPTED / REJECTED / FAILED 와 이유
```

- api는 `BatchComplete.json`이 올라와야 배치를 처리한다. MinIO가 그 파일이 생긴 것을 RabbitMQ로 알린다.
- 음원은 MinIO가 `transcoder` 버킷의 `originals/`로 복사한다. 그다음은 HTTP 전달과 같다(검증, 변환, `GET /releases/<id>`).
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

필요: AWS CLI(`aws login`으로 로그인), Terraform 1.15 이상, Docker, kubectl, envsubst

```sh
deploy/up.sh                      # 자원 만들기·이미지 빌드와 push·배포. 끝에 접속 주소를 출력한다
KUBECONFIG=deploy/kubeconfig kubectl -n transcoder get pods
API=http://<ALB 주소> samples/ingest/deliver.sh
STORAGE=aws API=http://<ALB 주소> samples/ingest/drop.sh
deploy/down.sh                    # S3 버킷 두 개와 DB 스냅샷만 남기고 전부 지운다
```

- 자원이 있는 동안 시간당 요금이 나온다(EKS 클러스터, 노드, RDS, NAT 게이트웨이, ALB). 다 쓰면 `deploy/down.sh`로 지운다.
- S3 버킷 두 개(`transcoder-media-<계정 번호>`, `transcoder-ingest-<계정 번호>`)는 Terraform이 아니라 `up.sh`가 없을 때만 만들고, `down.sh`는 지우지 않는다. 다음 `up.sh` 때 올려 둔 배치와 원본을 다시 쓰기 위해서다. 버킷에 든 파일만큼 S3 저장 요금이 계속 나오므로, 필요 없어지면 `aws s3 rb --force s3://<버킷>`으로 지운다.
- DB도 이어진다. `down.sh`는 앱을 멈춘 뒤 RDS 스냅샷을 만들고(가장 최근 것 하나만 남긴다) DB를 지운다. `up.sh`는 가장 최근 스냅샷으로 새 DB를 만든다. 버킷의 파일을 가리키는 행(유통사, 배치, 업로드)이 함께 돌아와야 api가 남은 파일을 다시 쓸 수 있어서다. 비밀번호는 매번 새로 만든다. RabbitMQ의 메시지는 이어지지 않으므로, 처리 중인 업로드나 변환이 없을 때 `down.sh`를 실행한다.
- 노드에서 S3로 가는 요청은 NAT 게이트웨이가 아니라 S3 게이트웨이 엔드포인트(무료)로 간다(`deploy/terraform/network.tf`). NAT 게이트웨이는 지나가는 데이터 GB당 요금을 받는다.
- `deploy/down.sh`는 무엇을 지울지 보여 주고, 아무것도 지우기 전에 한 번 묻는다. `-auto-approve`를 주면 묻지 않는다.
- 비밀번호(RDS, RabbitMQ)는 Terraform이 만들어 클러스터의 Secret에 바로 넣는다. `deploy/terraform/terraform.tfstate`에도 들어 있으므로 이 파일은 git에 넣지 않는다.
- 그래서 Terraform이 만든 자원의 기록(`terraform.tfstate`)은 `up.sh`를 실행한 폴더에만 있다. `down.sh`는 그 폴더에서 실행하고, 그 폴더(worktree)를 지우기 전에 실행한다. 기록이 없으면 `down.sh`는 아무것도 지우지 않고 멈추고, 자원은 AWS 콘솔에서 손으로 지워야 한다.
- IP가 바뀌면 `deploy/up.sh`를 다시 실행한다. 바뀐 IP로 허용 목록을 고친다.
- 유통사 계정은 IAM 사용자다: `scripts/add-distributor-account-aws.sh <유통사 id>`. 접근 키와 비밀 키가 한 줄로 한 번 출력된다. `deploy/down.sh`가 지운다.

## 테스트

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
