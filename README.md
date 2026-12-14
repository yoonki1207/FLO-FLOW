# FLO-FLOW

## 개요

유통사가 HTTP나 S3로 보낸 앨범을 받아 음원은 HLS로, 커버는 WebP로 변환합니다. 운영자는 백오피스에서 앨범별 접수 결과와 곡별 재생 가능 여부를 확인하고, 재생 가능한 음원을 웹에서 들어볼 수 있습니다.

커버와 음원은 서로 다른 큐에서 처리합니다. 손상된 커버가 들어와도 정상 음원은 변환을 계속합니다. [커버 규격과 처리 상태](src/transcoder/README.md#앨범-커버)

## 목적

- 유통사가 보낸 음원을 장애가 나도 누락 없이 처리합니다.
- 네트워크가 느려져도 끊기지 않고 재생할 수 있는 형식(AAC 64/128/256kbps HLS)으로 변환합니다.
- 대용량 파일을 배치로 받아도 처리량을 유지하도록, 변환 서버만 따로 늘릴 수 있게 합니다. [EKS 부하 테스트 결과](#테스트-결과)

## 아키텍처

<img width="860" height="591" alt="Screenshot 2026-12-13 at 9 14 12 PM" src="https://github.com/user-attachments/assets/c377cb62-df26-47ee-a290-1969a23f2342" />



### 디렉토리 구조

```
FLO-FLOW/
├── docs/                       계획과 문서
└── src/
    ├── frontend/               웹 화면. transcoder api를 호출합니다 (Vite 개발 서버 5173)
    └── transcoder/
        ├── api/                HTTP API (8080). 업로드와 전달을 받고, MySQL을 읽고 쓰는 유일한 앱
        ├── worker/             음원 검사와 커버 변환 (8081). ffprobe, ffmpeg, cwebp를 사용합니다
        ├── transcode-worker/   변환 (8082). 원본을 AAC 64/128/256kbps HLS로 바꿔 S3에 저장합니다
        ├── common/             앱끼리 공유하는 큐 이름과 메시지 타입
        ├── observability/      Prometheus 수집 설정, Grafana 데이터 소스와 대시보드
        ├── samples/ingest/     견본 유통사와 견본 전달을 보내는 스크립트
        ├── scripts/            유통사별 계정 생성(MinIO, AWS IAM) 등 운영 스크립트
        ├── deploy/             AWS 배포. Terraform, 쿠버네티스 파일, up.sh와 down.sh
        ├── compose.yaml        로컬 인프라 (RabbitMQ, MySQL, MinIO, Prometheus, Grafana)
        └── env.example         환경 변수 템플릿
```

### 기술 스택

```
Backend        Java 21.0
               Spring Boot 4.2
Messaging      RabbitMQ 4.4
Database       MySQL 8.4
Storage        MinIO RELEASE.2026-11 (S3 API)
               AWS SDK for Java 2.59
Media          FFmpeg 9.0 (ffmpeg, ffprobe)
               WebP (cwebp)
Observability  Prometheus 3.16
               Grafana 13.3
               Micrometer 1.18
Frontend       TypeScript 6.0
               React 19.3
               hls.js 1.7
               Vite 8.4
               Node.js 25.6

Test           JUnit 6.1
               Testcontainers 2.0
               Vitest 4.1
               React Testing Library 16.3
               ESLint 10.16
Infra          Docker Compose 5.5
AWS            EKS 1.37 (Auto Mode), RDS (MySQL 8.4), S3, SQS, ECR
               Terraform 1.17
```

## 환경 설정

### 필요한 프로그램


| 프로그램              | 버전                                | 쓰는 곳                                                                |
| ----------------- | --------------------------------- | ------------------------------------------------------------------- |
| JDK               | 21                                | transcoder 앱 빌드와 실행. Gradle은 wrapper(`./gradlew`)가 받으므로 따로 설치하지 않습니다 |
| Docker            | Compose 포함                        | 로컬 인프라, Testcontainers 테스트                                          |
| FFmpeg            | `ffmpeg`, `ffprobe`가 PATH에 있어야 합니다 | worker, transcode-worker와 그 테스트                                     |
| WebP 도구         | `cwebp`가 PATH에 있어야 합니다 | 커버 변환과 worker 테스트. macOS는 `brew install webp` |
| Node.js, npm      | 25                                | frontend                                                            |
| curl, jq, openssl, uuidgen |                           | `samples/ingest/`의 견본 스크립트. AWS 배포에도 curl과 jq가 필요합니다 |
| AWS CLI, Terraform, kubectl, envsubst | Terraform 1.15 이상 | AWS 배포(`deploy/up.sh`, `deploy/down.sh`)만. 로컬 개발에는 필요 없습니다 |


### env.example

필요할 때만 `env.example`을 복사해 수정합니다. 설정하지 않으면 `compose.yaml`과 `application.yaml`의 기본값을 사용합니다.

```sh
cd src/transcoder
cp env.example .env   # Docker Compose가 compose.yaml 옆의 .env를 알아서 읽습니다
```


| 변수                                             | 기본값                              | 설명                                      |
| ---------------------------------------------- | -------------------------------- | --------------------------------------- |
| `RABBITMQ_USERNAME`, `RABBITMQ_PASSWORD`       | `transcoder`, `transcoder-local` | RabbitMQ 계정. 앱 3개도 이 계정으로 접속합니다          |
| `MYSQL_HOST_PORT`                              | `3307`                           | MySQL의 호스트 포트. 바꾸면 api의 `DB_URL`도 바꿉니다   |
| `DB_USERNAME`, `DB_PASSWORD`                   | `transcoder`, `transcoder-local` | api가 쓰는 MySQL 계정                        |
| `DB_ROOT_PASSWORD`                             | `transcoder-local`               | MySQL root 비밀번호. Compose만 씁니다            |
| `S3_ACCESS_KEY`, `S3_SECRET_KEY`               | `transcoder`, `transcoder-local` | MinIO root 계정. 앱 3개도 이 계정으로 접속합니다        |
| `GRAFANA_ADMIN_USER`, `GRAFANA_ADMIN_PASSWORD` | `transcoder`, `transcoder-local` | Grafana 관리자 계정. Grafana가 처음 시작할 때만 적용됩니다 |


- env 파일은 Docker Compose만 읽습니다. Gradle로 띄운 앱은 읽지 않으므로, 값을 바꿨다면 같은 값을 셸에서 `export`하거나 IDE 실행 설정에 넣어야 합니다.
- `compose.yaml`의 `MINIO_NOTIFY_AMQP_*_INGEST` 변수는 지우면 안 됩니다. MinIO가 `ingest` 버킷 이벤트를 RabbitMQ로 보내는 설정이고, 이 설정이 없으면 api가 시작하지 않습니다. `compose.yaml`을 고친 뒤에는 `docker compose up -d --wait`를 다시 실행합니다.

아래 변수는 `env.example`에 없고, Docker Compose도 읽지 않습니다. 각 앱의 `application.yaml`이 `${DB_URL:jdbc:mysql://localhost:3307/transcoder}`처럼 읽는 값입니다. 앱이 MySQL, RabbitMQ, S3에 접속할 주소를 정합니다. 변수를 설정하지 않으면 콜론(`:`) 뒤의 기본값을 씁니다. 이 기본값은 `compose.yaml`이 띄운 컨테이너의 주소와 같으므로, 로컬 개발 모드에서는 설정하지 않아도 됩니다.

인프라가 로컬 컨테이너가 아닌 다른 곳에 있을 때만 설정합니다. 예를 들어 EKS에 배포하면서 MySQL은 Amazon RDS를, 저장소는 Amazon S3를 쓴다면 `DB_URL`과 `S3_ENDPOINT`를 그 주소로 바꿔야 합니다. 앱은 env 파일을 읽지 않습니다. 그래서 셸에서 `export`하거나, IDE 실행 설정이나 배포 환경의 환경 변수로 넣습니다.


| 변수                               | 기본값                                      | 쓰는 앱                          |
| -------------------------------- | ---------------------------------------- | ----------------------------- |
| `DB_URL`                         | `jdbc:mysql://localhost:3307/transcoder` | api                           |
| `RABBITMQ_HOST`, `RABBITMQ_PORT` | `localhost`, `5672`                      | api, worker, transcode-worker |
| `S3_ENDPOINT`                    | `http://localhost:9000`                  | api, worker, transcode-worker |
| `S3_REGION`                      | `us-east-1`                              | api, worker, transcode-worker |
| `S3_BUCKET`                      | `transcoder`                             | api, worker, transcode-worker |
| `S3_INGEST_BUCKET`               | `ingest`                                 | api                           |
| `INGEST_EVENTS_TARGET_ARN`       | `arn:minio:sqs::INGEST:amqp`             | api                           |
| `INGEST_EVENTS_QUEUE_URL`        | 없음                                       | api                           |

AWS 배포에서는 `deploy/up.sh`가 이 값들을 쿠버네티스 ConfigMap으로 넣습니다. 그 밖에 로컬 환경과 다른 점은 다음과 같습니다.

- `S3_ACCESS_KEY`, `S3_SECRET_KEY`를 비워 둡니다. 키가 비어 있으면 앱은 EKS Pod Identity가 파드에 주는 임시 자격 증명으로 S3에 접속합니다.
- `INGEST_EVENTS_TARGET_ARN`은 `ingest` 버킷 알림을 보낼 SQS 큐의 ARN입니다. S3는 RabbitMQ로 알림을 보내지 못합니다.
- `INGEST_EVENTS_QUEUE_URL`을 설정하면 api가 그 SQS 큐에서 알림을 받습니다. 로컬에서는 설정하지 않습니다.


## 실행 방법

### 개발 모드

1. 인프라를 띄웁니다. 모든 컨테이너가 healthy 상태가 될 때까지 기다립니다.
   ```sh
    cd src/transcoder
    docker compose up -d --wait
   ```
2. 앱 3개를 각각 다른 터미널에서 실행합니다. 먼저 각 터미널에서 `src/transcoder`로 이동합니다.
   ```sh
    ./gradlew :api:bootRun
    ./gradlew :worker:bootRun
    ./gradlew :transcode-worker:bootRun
   ```

    각 앱이 인프라에 연결되는지 확인합니다.
   ```sh
   curl localhost:8080/actuator/health   # api
   curl localhost:8081/actuator/health   # worker
   curl localhost:8082/actuator/health   # transcode-worker
   ```
3. 새 터미널에서 저장소 루트로 이동해 웹 화면을 띄웁니다. 이때 api가 먼저 실행 중이어야 합니다.
   ```sh
    cd src/frontend
    npm install
    npm run dev   # localhost:5173
   ```
4. (선택) 견본 데이터를 넣습니다. `src/transcoder`에서 실행합니다.
   ```sh
    samples/ingest/deliver.sh   # HTTP로 앨범 전달: 견본 유통사 2곳 등록, 견본 전달 6건
    samples/ingest/drop.sh      # S3 배치 전달: 견본 유통사 등록, 계정 생성, ingest 버킷에 배치 업로드
   ```

`drop.sh` 실행 후 [배치 목록](http://localhost:5173/ingest-batches)에서 해당 배치를 열고 `album` 행의 **앨범 상세**를 누릅니다. HTTP로 보낸 앨범은 `deliver.sh`가 출력한 `/releases/<id>` 경로를 웹 화면 주소 뒤에 붙여 엽니다. 곡명을 누르면 작사·작곡·편곡, 원본 파일과 거절 사유를 볼 수 있습니다.

### 음원 재생

앨범 상세에서 재생 가능한 곡을 펼쳐 **업로드 상세**를 누르거나, 업로드 목록에서 재생 아이콘이 붙은 파일 이름을 선택하면 상세 화면(`/uploads/{id}`)에 플레이어가 표시됩니다. 새로 올린 파일은 변환이 끝나면 같은 화면에 플레이어가 나타납니다. 재생 버튼을 누르면 음악이 시작됩니다.

재생 위치를 드래그하거나 10초씩 앞뒤로 이동할 수 있습니다. hls.js는 연결 상태에 맞춰 음질을 자동으로 조절하며 64, 128, 256kbps 중 하나를 직접 선택할 수도 있습니다. 브라우저의 내장 HLS 기능으로 재생할 때는 브라우저가 음질을 선택합니다.

API 사용법과 상태 값은 [src/transcoder/README.md](src/transcoder/README.md)에 있습니다.

접속 주소:


| 서비스            | 주소                                                            |
| -------------- | ------------------------------------------------------------- |
| 웹 화면           | [http://localhost:5173](http://localhost:5173)                |
| api            | [http://localhost:8080](http://localhost:8080)                |
| RabbitMQ 관리 화면 | [http://localhost:15672](http://localhost:15672)              |
| MinIO 콘솔       | [http://localhost:9001](http://localhost:9001) (S3 API는 9000) |
| Grafana        | [http://localhost:3001](http://localhost:3001)                |
| Prometheus     | [http://localhost:9091](http://localhost:9091)                |
| MySQL          | localhost:3307                                                |


종료:

```sh
docker compose down      # 컨테이너 중지 및 삭제
docker compose down -v   # 볼륨까지 지우려면
```

테스트 명령어는 저장소 루트에서 한 줄씩 실행합니다.

```sh
cd src/transcoder && ./gradlew build   # Docker, FFmpeg, cwebp 필요
cd src/frontend && npm test -- --run   # 프론트엔드 테스트
cd src/frontend && npm run lint        # 프론트엔드 린트
```

### EKS 배포

서울 리전(`ap-northeast-2`)의 EKS Auto Mode 클러스터 하나에 앱 4개(api, worker, transcode-worker, frontend)와 RabbitMQ를 올립니다. MySQL은 RDS에서 실행하고 저장소로는 S3를 씁니다. `src/transcoder`에서 아래 명령어를 실행하기 전에 `aws login`으로 AWS CLI에 로그인해야 합니다.

```sh
deploy/up.sh     # 자원 만들기, 이미지 빌드와 push, 배포. 끝에 접속 주소(ALB)를 출력합니다
KUBECONFIG=deploy/kubeconfig kubectl -n transcoder get pods
deploy/down.sh   # S3 버킷 두 개와 DB 스냅샷을 남기고 배포 자원을 지웁니다
```

- 처리가 끝나면 `deploy/down.sh`로 시간당 요금이 나가는 자원을 지웁니다. 보관한 S3 파일과 DB 스냅샷에는 저장 요금이 계속 나옵니다.
- 예전 배포에서 Terraform이 버킷을 관리하고 있다면 같은 폴더에서 `deploy/up.sh --migrate-buckets`를 한 번 실행합니다. 기존 버킷과 파일은 그대로 씁니다.
- `down.sh`는 `up.sh`를 실행한 폴더(worktree)에서 실행합니다. Terraform이 만든 자원의 기록(`deploy/terraform/terraform.tfstate`)이 git에 없고 그 폴더에만 있습니다.
- 접속 주소와 클러스터 API는 `up.sh`를 실행한 컴퓨터의 IP에서만 열립니다. api에 로그인 기능이 없기 때문입니다.

구성도, AWS에서 견본 스크립트를 실행하는 방법, 유통사 IAM 계정은 [src/transcoder/README.md](src/transcoder/README.md#awseks에-올리기)에 있습니다.

## 테스트 결과

2026년 12월 12~14일 AWS 서울 리전의 EKS Auto Mode에서 S3로 받은 음원 배치 18건을 처리했습니다. **1,728곡 모두 변환에 성공했습니다**(거절 0곡, 실패 0곡).

### 1GB 배치에서 변환 워커 수에 따른 처리 시간

변환 워커(`transcode-worker`) 1개로 앨범 2개(24곡)를 처리했을 때, 배치 시작 후 22초에 파일 복사가 끝났고 31초에 전곡이 검증을 통과했습니다. 마지막 곡까지 변환을 마치는 데는 총 289초가 걸렸습니다. 변환이 병목이어서 `api`와 검증용 `worker`는 각각 1개로 유지하고 변환 워커 수를 늘려 가며 측정했습니다.

| 변환 워커 수 (고정) | 전체 처리 시간 | 1개 대비 처리량 | 곡/분 | GB/시간 | 추정 처리 비용 |
|---:|---:|---:|---:|---:|---:|
| 1개 | 4분 49초 | 1.00배 | 5.0 | 12.46 | $0.049 |
| 2개 | 2분 29초 | 1.94배 | 9.7 | 24.16 | $0.036 |
| 4개 | 1분 26초 | 3.36배 | 16.7 | 41.86 | $0.029 |
| **8개** | **55초** | **5.25배** | 26.2 | 65.45 | $0.027 |
| 12개 | 47초 | 6.15배 | 30.6 | 76.60 | $0.027 |

**워커를 1개로 고정했을 때보다 8개로 고정했을 때 전체 처리 시간이 81% 줄었습니다.** 8개에서 12개로 늘리자 8초 더 줄었습니다. 12개일 때는 곡마다 검증이 끝나는 즉시 변환을 시작했습니다. 이때부터는 파일 복사와 검증 속도가 처리량을 제한했습니다.

### RabbitMQ 작업 수에 따른 자동 확장

FFmpeg는 한 곡을 변환하는 동안 CPU 코어 하나를 거의 다 씁니다. CPU 사용률만으로는 몇 곡이 밀렸는지 알기 어려워 RabbitMQ에서 대기 중이거나 처리 중인 작업 수를 [KEDA의 확장 기준](src/transcoder/deploy/k8s/autoscaling.yaml)으로 삼았습니다. 자동 확장 실험은 모두 워커 1개로 시작했습니다. 전체 처리 시간에는 워커가 늘어나는 시간도 포함됩니다.

5GB 배치는 기존 실험 2회에 7회를 추가해 워커 상한별로 **3회 평균**을 구했습니다. 1GB와 10GB는 설정별로 한 번씩 측정했습니다.

| 배치 | 변환 워커 수 | 확장 완료 시점 | 전체 처리 시간 | 곡/분 | GB/시간 | 추정 처리 비용 |
|---|---:|---:|---:|---:|---:|---:|
| 1GB (24곡) | 1~12개 | 1분 34초 | 1분 42초 | 14.1 | 35.29 | $0.126 |
| **1GB (24곡)** | **1~8개 (현재 설정)** | 1분 21초 | **1분 44초** | 13.8 | 34.62 | $0.074 |
| 5GB (120곡) | 1~12개 | 1분 28초 | 3분 12초 | 37.6 | 93.92 | $0.207 |
| 5GB (120곡) | 1~10개 | 1분 29초 | 3분 30초 | 34.3 | 85.86 | $0.189 |
| **5GB (120곡)** | **1~8개 (현재 설정)** | 1분 15초 | **4분 1초** | 29.9 | 74.73 | $0.163 |
| 10GB (240곡) | 1~12개 | 1분 29초 | 5분 | 48.0 | 120.00 | $0.314 |
| **10GB (240곡)** | **1~8개 (현재 설정)** | 1분 18초 | **7분 25초** | 32.4 | 80.90 | $0.283 |

- **1GB**에서는 워커 12개가 모두 준비되고 8초 뒤에 배치가 끝났습니다. 상한이 8개일 때보다 전체 처리 시간은 2초 짧고 추정 비용은 $0.052 높았습니다.
- **5GB**에서는 워커 상한을 8개에서 12개로 높이자 평균 처리 시간이 49초(20%) 줄고 추정 비용은 $0.044(27%) 늘었습니다. 8개에서 10개로 늘릴 때 31초, 10개에서 12개로 늘릴 때 18초를 단축했습니다.
- **10GB**에서는 최대 12개로 처리한 배치가 최대 8개로 처리한 배치보다 2분 25초(33%) 빨리 끝났습니다. 추정 비용은 $0.031(11%) 더 들었습니다. 두 실험은 노드 구성이 달랐고, 원본 복사에도 각각 2분 29초와 3분 55초가 걸렸습니다.

<details>
<summary>5GB 배치의 회차별 처리 시간과 추정 비용</summary>

워커 상한 8개와 12개의 첫 번째 측정값은 기존 실험 결과입니다. 추가 7회에서도 840곡 모두 변환에 성공했습니다.

| 워커 상한 | 1회차 | 2회차 | 3회차 | 처리 시간 표본 표준편차 |
|---:|---:|---:|---:|---:|
| 8개 | 234초 / $0.163 | 247초 / $0.165 | 242초 / $0.162 | 6.56초 |
| 10개 | 206초 / $0.194 | 211초 / $0.188 | 212초 / $0.186 | 3.21초 |
| 12개 | 191초 / $0.209 | 191초 / $0.206 | 193초 / $0.206 | 1.15초 |

상한 10개의 첫 실험에서는 자동 축소가 지연됐습니다. 이후 실험을 위해 노드 구성을 복구한 비용($0.038)은 배치 처리 비용에서 제외했습니다.

</details>

### 워커 1개당 처리 속도

5GB 추가 실험 7회의 로그로 4분짜리 WAV 음원을 처리하는 워커 1개당 속도를 추정했습니다.

| 워커 | 초당 처리량 | 곡당 평균 시간 | 산출 근거 |
|---|---:|---:|---|
| 검증 (`worker`) | 1.82곡/초 | 0.55초 | 총 331초 동안 604곡 검증 완료 |
| 변환 (`transcode-worker`) | 0.084곡/초 | 11.9초 | 파드별 결과 발행 간격 770개, 합계 9,159초 |

- 검증은 원본 파일을 기다리는 시간의 영향을 줄이기 위해, API 조회 시 검증을 마치지 않은 등록 음원이 4곡 이상일 때만 다음 조회까지의 시간과 검증 완료 곡 수를 집계했습니다.
- 변환은 같은 파드가 연속으로 두 곡의 결과를 발행한 시각의 차이로 계산했습니다. 원본 다운로드, FFmpeg 실행, HLS 파일 업로드와 결과 발행이 포함됩니다.

### 측정 방법과 범위

- 부하 테스트는 음원만을 대상으로 진행했습니다. 커버 전송과 이미지 변환 시간은 포함하지 않았습니다.
- [부하 테스트 스크립트](src/transcoder/samples/ingest/load-test.sh)로 4분짜리 스테레오 노이즈 WAV(16비트, 44.1kHz, 약 42.3MB)를 복사해 배치를 만들었습니다. 표의 용량과 시간당 처리량은 스크립트 기준으로 24곡을 1GB로 계산했습니다.
- S3에 업로드 완료 신호(`BatchComplete.json`)를 올린 뒤 스크립트가 전곡 변환 성공을 확인할 때까지 걸린 시간을 측정했습니다. 원본 업로드와 테스트 데이터 준비 시간은 제외했습니다. API 조회 간격은 1GB(1~8개), 5GB(세 설정 모두), 10GB(1~12개)에서 1초, 워커 1개 고정과 10GB(1~8개)에서 5초, 나머지 구성에서 2초였습니다.
- 실험에 따라 파드당 CPU 요청량(0.5 또는 1코어)과 노드 구성이 달랐습니다. 100GB와 1TB, 여러 배치의 동시 수신, HTTP 동시 업로드는 측정하지 않았습니다.
- 비용은 클러스터 사용료와 S3 요청 요금으로 추정했습니다. 자동 확장 시 노드 수가 실험 전과 같아질 때까지의 추가 요금을 포함했고, 파일 보관료는 제외했습니다.

[AWS 부하 테스트 실행 방법](src/transcoder/README.md#aws-부하-테스트)
