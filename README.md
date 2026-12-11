# FLO-FLOW

## 개요

- 음원 유통사가 보내는 미디어 파일을 처리하는 파이프라인

## 목적

- 대용량 파일을 배치로 처리하는 아키텍처 구축

## 아키텍처

- 아키텍처 draw.io로 그린 그림

### 디렉토리 구조

```
FLO-FLOW/
├── docs/                       계획과 문서
└── src/
    ├── frontend/               웹 화면. transcoder api를 호출한다 (Vite 개발 서버 5173)
    └── transcoder/
        ├── api/                HTTP API (8080). 업로드와 전달을 받고, MySQL을 읽고 쓰는 유일한 앱
        ├── worker/             업로드 검증 (8081). S3의 원본을 ffprobe로 검사한다
        ├── transcode-worker/   변환 (8082). 원본을 AAC 64/128/256kbps HLS로 바꿔 S3에 저장한다
        ├── common/             앱끼리 공유하는 큐 이름과 메시지 타입
        ├── observability/      Prometheus 수집 설정, Grafana 데이터 소스와 대시보드
        ├── samples/ingest/     견본 유통사와 견본 전달을 보내는 스크립트
        ├── scripts/            유통사별 MinIO 계정 생성 등 운영 스크립트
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
Observability  Prometheus 3.16
               Grafana 13.3
               Micrometer 1.18
Frontend       TypeScript 6.0
               React 19.3
               Vite 8.4
               Node.js 25.6

Test           JUnit 6.1
               Testcontainers 2.0
               Vitest 4.1
               React Testing Library 16.3
               ESLint 10.16
Infra          Docker Compose 5.5
```

## 환경 설정

### 필요한 프로그램


| 프로그램              | 버전                                | 쓰는 곳                                                                |
| ----------------- | --------------------------------- | ------------------------------------------------------------------- |
| JDK               | 21                                | transcoder 앱 빌드와 실행. Gradle은 wrapper(`./gradlew`)가 받으므로 따로 설치하지 않는다 |
| Docker            | Compose 포함                        | 로컬 인프라, Testcontainers 테스트                                          |
| FFmpeg            | `ffmpeg`, `ffprobe`가 PATH에 있어야 한다 | worker, transcode-worker와 그 테스트                                     |
| Node.js, npm      | 25                                | frontend                                                            |
| curl, jq, openssl |                                   | `samples/ingest/`의 견본 스크립트                                          |


### env.example

팔요시에만 `env.example`을 복사해 고칩니다. 설정하지 않으면 `compose.yaml`과 `application.yaml`의 기본 값을 사용합니다.

```sh
cd src/transcoder
cp env.example .env   # Docker Compose가 compose.yaml 옆의 .env를 알아서 읽는다
```


| 변수                                             | 기본값                              | 설명                                      |
| ---------------------------------------------- | -------------------------------- | --------------------------------------- |
| `RABBITMQ_USERNAME`, `RABBITMQ_PASSWORD`       | `transcoder`, `transcoder-local` | RabbitMQ 계정. 앱 3개도 이 계정으로 접속한다          |
| `MYSQL_HOST_PORT`                              | `3307`                           | MySQL의 호스트 포트. 바꾸면 api의 `DB_URL`도 바꾼다   |
| `DB_USERNAME`, `DB_PASSWORD`                   | `transcoder`, `transcoder-local` | api가 쓰는 MySQL 계정                        |
| `DB_ROOT_PASSWORD`                             | `transcoder-local`               | MySQL root 비밀번호. Compose만 쓴다            |
| `S3_ACCESS_KEY`, `S3_SECRET_KEY`               | `transcoder`, `transcoder-local` | MinIO root 계정. 앱 3개도 이 계정으로 접속한다        |
| `GRAFANA_ADMIN_USER`, `GRAFANA_ADMIN_PASSWORD` | `transcoder`, `transcoder-local` | Grafana 관리자 계정. Grafana가 처음 시작할 때만 적용된다 |


- env 파일은 Docker Compose만 읽습니다. Gradle로 띄운 앱은 읽지 않으므로, 값을 바꿨다면 같은 값을 셸에서 `export`하거나 IDE 실행 설정에 넣어야 합니다.
- `compose.yaml`의 `MINIO_NOTIFY_AMQP_*_INGEST` 변수는 지우지 안 됩니다. MinIO가 `ingest` 버킷 이벤트를 RabbitMQ로 보내는 설정이고, 이 설정이 없으면 api가 시작하지 않습니다. `compose.yaml`을 고친 뒤에는 `docker compose up -d --wait`를 다시 실행한다.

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


## 실행 방법

### 개발 모드

1. 인프라를 띄운다. 모든 컨테이너가 healthy가 될 때까지 기다린다.
   ```sh
    cd src/transcoder
    docker compose up -d --wait
   ```
2. 앱 3개를 터미널을 나눠 띄운다. `src/transcoder`에서 실행한다.
   ```sh
    ./gradlew :api:bootRun
    ./gradlew :worker:bootRun
    ./gradlew :transcode-worker:bootRun
   ```

    각 앱이 인프라에 닿는지 확인한다.
   ```sh
   curl localhost:8080/actuator/health   # api
   curl localhost:8081/actuator/health   # worker
   curl localhost:8082/actuator/health   # transcode-worker
   ```
3. 새 터미널에서 저장소 루트 기준으로 웹 화면을 띄운다. api가 먼저 떠 있어야 한다.
   ```sh
    cd src/frontend
    npm install
    npm run dev   # localhost:5173
   ```
4. (선택) 견본 데이터를 넣는다. `src/transcoder`에서 실행한다.
   ```sh
    samples/ingest/deliver.sh   # HTTP로 앨범 전달: 견본 유통사 2곳 등록, 견본 전달 6건
    samples/ingest/drop.sh      # S3 배치 전달: 견본 유통사 등록, 계정 생성, ingest 버킷에 배치 업로드
   ```

API 사용법과 상태 값은 [src/transcoder/README.md](src/transcoder/README.md)에 있다.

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
docker compose down      # 데이터는 남긴다
docker compose down -v   # 데이터까지 지운다
```

테스트 (저장소 루트에서 한 줄씩 실행한다):

```sh
cd src/transcoder && ./gradlew build   # 백엔드 빌드와 전체 테스트. Docker와 FFmpeg가 필요하다
cd src/frontend && npm test -- --run   # 프론트엔드 테스트
cd src/frontend && npm run lint        # 프론트엔드 린트
```

### EKS 배포

아직 구성하지 않았다. 앱의 컨테이너 이미지(Dockerfile)와 쿠버네티스 매니페스트가 없다. 앱은 위 [앱만 읽는 변수](#envexample)로 RabbitMQ, MySQL, S3 주소를 바꿀 수 있다.

## 테스트 결과

대용량 파일 배치 처리에서 처리량과 병목을 확인하는 트래픽 테스트. 아직 측정하지 않았다.

### 테스트 환경


| 항목  | 로컬                              | EKS |
| --- | ------------------------------- | --- |
| CPU | Apple M3, 8코어                   |     |
| 메모리 | 16GB                            |     |
| OS  | macOS 27.2                      |     |
| 구성  | Docker Compose 인프라, 앱마다 인스턴스 1개 |     |


### 테스트 조건


| 시나리오     | 입력                     | 조건                                        | 보는 지표                                          |
| -------- | ---------------------- | ----------------------------------------- | ---------------------------------------------- |
| HTTP 업로드 | `POST /api/v1/uploads` | TPS, 동시 요청 수, 파일 크기와 형식(WAV/FLAC, 최대 1GB) | 응답 시간(p95, p99), 에러율                           |
| S3 배치 수신 | `ingest` 버킷에 배치 업로드    | 배치당 앨범 수, 곡 수, 전체 데이터 크기                  | `Ack.json`이 써지기까지 걸린 시간, 모든 곡의 변환이 끝나기까지 걸린 시간 |
| 변환 확장    | 변환 요청 큐                | transcode-worker 인스턴스 수                   | 분당 변환한 곡 수, 큐에 쌓인 메시지 수                        |


지표는 Grafana의 transcoder 대시보드(큐별 메시지 수, 메시지당 처리 시간, 리스너 실패 수, api HTTP 요청)와 각 인스턴스의 CPU, 메모리 사용량으로 본다.

### 결과

(측정 후 기입)