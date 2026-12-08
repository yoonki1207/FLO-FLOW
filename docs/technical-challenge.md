# 기술적 도전과 트러블슈팅

1. [처리 불가 파일이 남는 문제](#처리-불가-파일이-남는-문제): RabbitMQ 장애 때 업로드가 `PENDING`에 멈추던 문제를 Transactional Outbox로 해결
2. [AI 리뷰가 일어날 수 없는 경우를 버그로 판단한 문제](#ai-리뷰가-일어날-수-없는-경우를-버그로-판단한-문제): 문제를 판단하는 기준을 저장소 규칙으로 정리
3. [판정이 사라지면 정상 파일이 `FAILED`로 끝나는 문제](#판정이-사라지면-정상-파일이-failed로-끝나는-문제): worker의 판정이 api에 도착하지 못해 정상 파일이 `FAILED`로 굳던 문제를, `PENDING` 업로드의 검증 요청을 outbox에 다시 써서 해결
4. [판정 순서에 따라 변환이 빠지거나 두 번 시작되는 문제](#판정-순서에-따라-변환이-빠지거나-두-번-시작되는-문제): 같은 업로드의 판정이 여러 개 올 때 변환 요청이 빠지거나 중복되던 문제를, `READY`를 되돌리지 않는 규칙과 조건부 UPDATE로 해결

---

## 처리 불가 파일이 남는 문제

RabbitMQ 장애가 나면, 이미 S3와 DB에 저장된 업로드가 더 이상 처리되지 않고 남는 문제.

### S — 상황

업로드 API는 요청 하나에서 세 곳에 차례로 쓴다.

1. S3에 원본 저장
2. MySQL에 업로드 행(`PENDING`) 저장 후 커밋
3. RabbitMQ에 검증 요청 발행 → worker가 받아 검증하고 결과를 돌려준다

2와 3은 서로 다른 시스템이라, 둘이 함께 성공하거나 함께 실패하도록 묶을 수 없다(이중 쓰기).

**재현 (2026-12-01)**: RabbitMQ를 멈추고 업로드했다.

- 클라이언트는 `500`을 받았다.
- 서버에는 S3 파일과 `PENDING` 행이 남았다.
- RabbitMQ를 다시 켠 뒤에도 그 업로드는 `PENDING` 그대로였다. 메시지를 다시 보낼 주체가 없다.
- 클라이언트가 실패로 알고 다시 올리면 같은 파일이 두 번 저장된다.

### T — 과제

- DB에 커밋된 업로드는 반드시 검증 요청으로 이어지게 한다.
- RabbitMQ 장애가 업로드 실패로 번지지 않게 한다. 요청은 받고, 처리는 브로커가 돌아온 뒤 이어간다.
- "보냈다"는 기록은 브로커가 실제로 받았을 때만 남긴다.

### A — 행동

1. **단계별 장애 분석.** S3, MySQL, RabbitMQ 장애와 중간 종료, 응답 유실, 결과 반영 실패를 하나씩 따져 남는 상태를 정리했다. 결과는 세 종류였다. 주인 없는 파일(쓰레기), 영원히 `PENDING`(멈춤), 중복 업로드(중복). 가장 나쁜 "멈춤"은 2와 3 사이의 이중 쓰기에서 생겼다.
2. **대안 검토.**
   - 순서를 바꾸면 반대 방향의 불일치가 생긴다(메시지는 갔는데 행이 없음).
   - `@Transactional`은 DB만 묶고 브로커는 묶지 못한다.
   - 그래서 **Transactional Outbox**를 골랐다.
3. **구현.**
   - `outbox_messages` 테이블을 추가하고(Flyway V3), 업로드 행과 "보낼 메시지"를 **한 트랜잭션**에 저장한다. 요청 처리 중에는 RabbitMQ를 건드리지 않는다.
   - S3 업로드는 트랜잭션 밖에 둔다. 1GB 업로드 동안 DB 연결을 붙잡지 않기 위해서다.
   - `enqueue`는 `Propagation.MANDATORY`로, 트랜잭션 밖에서 부르면 바로 실패한다.
   - 릴레이가 1초마다 안 보낸 메시지를 발행한다. **수신 확인(publisher confirm)** 을 받고, 어느 큐에도 들어가지 않은 메시지(**mandatory + returns**)가 아닐 때만 "보냄"으로 표시한다. 브로커에 연결할 수 없으면 멈췄다가 다음 주기에 다시 보낸다.
   - 메시지는 디스크에 저장되는 방식(persistent)으로, 큐는 재시작해도 남는 방식(durable)으로 둔다. 브로커를 재시작해도 메시지가 남는 것을 실험으로 확인했다.
4. **테스트.** 단위 테스트로 트랜잭션 순서와 수신 확인, 거부, 반송, 연결 불가를 확인했다. 통합 테스트(Testcontainers)로 실제 브로커의 수신 확인 뒤 표시, 큐가 없는 메시지 보존, 트랜잭션 밖 호출 거부를 확인했다.

### R — 결과

같은 장애를 다시 재현해 비교했다.

| | 적용 전 | 적용 후 |
|---|---|---|
| RabbitMQ 장애 중 업로드 응답 | `500` | `201` (0.015초) |
| 장애 중 서버 상태 | 파일 + `PENDING` 행, 보낼 메시지 없음 | 파일 + `PENDING` 행 + outbox에 대기 중인 메시지 |
| RabbitMQ 복구 뒤 | 영원히 `PENDING` | 릴레이가 자동으로 보내 `READY` |

- 테스트 57개 통과 (api 42개, worker 15개)
- 메시지는 "최소 한 번" 전달된다. 같은 메시지가 두 번 갈 수 있지만, worker와 api는 같은 메시지를 두 번 처리해도 결과가 같다.

**이후 해결한 과제**

- 판정을 DB에 반영할 때 MySQL이 꺼져 있으면, 판정이 결과 DLQ에 갇히고 행은 `PENDING`으로 남았다. outbox로는 막을 수 없다. → `PENDING` 마감 시간을 넣었다(PR #10). 10분 안에 판정이 반영되지 않으면 `FAILED`로 바꿨다. 그 뒤 `FAILED`로 바꾸기 전에 검증을 다시 요청하도록 고쳤다([판정이 사라지면 정상 파일이 `FAILED`로 끝나는 문제](#판정이-사라지면-정상-파일이-failed로-끝나는-문제)).
- MySQL 장애 때 남는 주인 없는 S3 파일 → 저장된 지 7일이 지나면 지운다(PR #13).
- 보낸 outbox 행 → 보낸 지 7일이 지나면 지운다(PR #12).

**남은 과제**

- worker가 판정을 보낼 때는 아직 수신 확인을 받지 않는다. 판정이 사라지면 10분 뒤의 재요청이 복구한다([판정이 사라지면 정상 파일이 `FAILED`로 끝나는 문제](#판정이-사라지면-정상-파일이-failed로-끝나는-문제)).
- api를 여러 대 띄우면 릴레이가 같은 행을 동시에 보낼 수 있다. api 스케일 아웃은 지금 급한 일이 아니어서 api를 한 대로 고정해 운영한다(2026-12-08 결정). 한 대에서는 이 중복이 생기지 않으므로 지금은 고치지 않는다. 여러 대로 늘리려면 먼저 릴레이의 조회(`findTop100ByPublishedAtIsNullOrderByIdAsc`)에 행 잠금(`SKIP LOCKED`)을 넣어야 한다.

---

## AI 리뷰가 일어날 수 없는 경우를 버그로 판단한 문제

AI(Claude Code)에게 PR 리뷰를 맡겼더니, 실제로는 일어날 수 없는 경우를 버그로 판단해 머지를 막았다. 리뷰대로 고친 코드는 더 복잡해지기만 했고, 막아 준 문제는 없었다.

### 문제

**상황 (2026-12-02)**: 열린 PR들을 "문제가 없으면 머지"하라고 AI에게 맡겼다. 그중 PR #13은 DB 행 없이 S3에만 남은 원본("주인 없는 파일")을 지우는 작업이다. 원본 키는 `originals/{업로드 id}.{확장자}`이고, 파일 이름에서 업로드 id를 읽지 못하면 그 파일은 건드리지 않는다.

```java
// 고치기 전: 파일 이름이 UUID로 읽히면 업로드 id로 본다
try {
    return Optional.of(UUID.fromString(name.substring(0, dot)));
} catch (IllegalArgumentException e) {
    return Optional.empty();
}
```

**AI의 지적**: Java의 `UUID.fromString`은 `1-2-3-4-5` 같은 짧은 문자열도 받아들인다(`00000001-0002-0003-0004-000000000005`로 읽는다). 그래서 `originals/1-2-3-4-5.wav`는 "id가 없는 키"로 걸러지지 않고, 7일 뒤 주인 없는 파일로 지워진다. AI는 이 동작을 JDK에서 직접 실행해 확인한 뒤 "머지 전에 고칠 것"으로 분류했고, 리뷰대로 고친 커밋이 PR에 올라갔다.

```java
// 고친 뒤: 읽은 id를 다시 문자열로 바꿔 원래 이름과 같을 때만 인정한다
String candidate = name.substring(0, dot);
UUID id;
try {
    id = UUID.fromString(candidate);
} catch (IllegalArgumentException e) {
    return Optional.empty();
}
return id.toString().equals(candidate) ? Optional.of(id) : Optional.empty();
```

**다시 따져 보니** 문제가 아니었다.

- `originals/`에 파일을 쓰는 곳은 `UploadService` 하나뿐이고, 키의 id는 항상 `UUID.toString()`의 표준 36자 형식이다. 그런 키는 생길 수 없다.
- 생기더라도 예외는 나지 않는다. 지워지는 것은 어떤 업로드도 가리키지 않는 파일이니, 이 작업의 목적대로 동작한 것이다.
- 고친 코드는 실행 비용은 같고, 읽는 비용만 늘었다.

| | 고치기 전 | 고친 뒤 |
|---|---|---|
| 메서드 본문 | 10줄 | 15줄 (주석 2줄 포함) |
| 분기 수 (순환 복잡도) | 3 | 4 |
| 읽는 사람이 알아야 할 것 | "UUID로 읽히면 업로드 id" | 여기에 더해 `UUID.fromString`이 짧은 형식도 받는다는 JDK 동작 |
| 실행 비용 | 키 하나당 짧은 문자열 처리 | 같음 (36자 비교 한 번 추가) |

### 원인

AI의 판단 과정을 되짚으면 네 가지가 겹쳤다.

1. **동작을 증명한 것을 문제를 증명한 것으로 착각했다.** "이 함수는 이 값에서 이상하게 동작한다"는 확인했지만, "누가 이 값을 넣는가"는 찾지 않았다. 증명이 깔끔해서 오히려 더 확신했다.
2. **시스템이 아니라 주석을 기준으로 판단했다.** 주석에 적힌 "이 앱이 쓰지 않은 키는 건드리지 않는다"와 코드가 다르다는 것을 곧바로 버그로 봤다.
3. **심각도가 거꾸로 매겨졌다.** 같은 리뷰에서 "DB가 비어 있거나 다른 DB를 보면 7일 지난 원본이 전부 지워진다"는 위험은 "막지는 않음"으로 적었다. 이쪽이 운영 실수 하나로 일어나고 피해도 훨씬 크다. 코드 결함은 재현 한 줄로 보여 줄 수 있고 운영 위험은 설계 의견처럼 보이니, 증명하기 쉬운 쪽을 더 심각하게 본 것이다.
4. **리뷰어는 무언가를 찾아내는 쪽으로 기울기 쉽다.** 지적 하나가 곧 머지 보류로 이어지는 구조에서는 이 기울기가 그대로 결과가 된다.

### 해결

- 고친 커밋을 되돌려 PR을 원래 코드로 돌렸다. 리뷰의 "머지 전에 고칠 것"은 철회한다고 PR에 남긴 뒤 머지했다.
- 같은 실수는 리뷰뿐 아니라 코드를 쓰거나 고칠 때도 생긴다. 일어나지 않는 경우를 막는 방어 코드가 그렇다. 그래서 판단 기준을 저장소의 `CLAUDE.md`에 "Judging what can go wrong" 섹션으로 넣었다. 대화가 아니라 저장소에 두어야 다음 작업과 다른 에이전트도 같은 기준을 따른다.

규칙의 핵심은 다음과 같다.

- 무언가를 문제로 다루기 전에(검사 추가, 코드 수정, 수정 요청) 두 가지를 보인다.
  1. **경로**: HTTP 요청, 업로드 파일, 큐 메시지, 스케줄 실행, 운영자 조작 같은 시스템의 실제 입력에서 그 경우에 이르는 길. 그 입력을 만드는 코드를 찾아야 한다.
  2. **피해**: 사용자나 운영자가 겪게 될 잘못된 상태, 데이터 손실, 오류.
- 둘 중 하나라도 없으면 코드를 추가하지 않는다. 알아둘 만하면 한 문장으로 말하고 넘어간다.
- 이 프로젝트 코드만 쓰는 데이터는 그 형식을 믿는다. 요청 필드나 업로드 파일 내용 같은 외부 입력만 검사한다.
- 서비스 다운, 단계 사이의 중단, 메시지 중복, 잘못된 설정, 비워진 DB 같은 환경 장애를, 코드가 스스로 규칙을 어겨야 생기는 경우보다 먼저 따진다.
- 리뷰에서는 경로와 피해를 둘 다 보인 지적만 머지를 막는다. "고칠 것 없음"도 정상적인 결과다.

### 결과

이번 리뷰의 두 지적에 규칙을 적용하면 판단이 뒤집힌다.

| 지적 | 경로 | 피해 | 판단 |
|---|---|---|---|
| 짧은 UUID 형식의 키가 지워진다 | 없음: 그런 키를 쓰는 코드가 없다 | 없음: 주인 없는 파일이 지워질 뿐이다 | 코드를 추가하지 않는다 |
| DB가 비었거나 다른 DB를 보면 원본이 한꺼번에 지워진다 | 있음: MySQL만 초기화하고 MinIO는 남기는 운영 실수 | 큼: 7일 지난 원본 전부 | 머지를 막을 근거가 되는 위험이다. 코드로 막지 않고 운영 경고로 남겼다(아래 **주의**) |

- PR #13은 더 단순한 원래 코드로 머지됐다.
- 문제를 판단하는 기준이 저장소 규칙이 되어, 코드 작성과 리뷰에 똑같이 적용된다.

**주의: 비어 있거나 다른 DB로 api를 띄우지 않는다**

주인 없는 파일 정리는 DB에 행이 없는 원본을 지운다. 그래서 DB가 살아 있지만 비어 있으면 위험하다.

| DB 상태 | 행 조회 결과 | 지워지는 원본 |
|---|---|---|
| 꺼져 있음 | 조회가 실패해 그 실행이 멈춘다 | 없음 |
| 비어 있음 (MySQL 데이터만 초기화하고 MinIO는 남김) | "행 없음" | 저장된 지 7일이 지난 원본 전부 |
| 다른 DB (`DB_URL`이 다른 곳을 가리킴) | 그 DB에 없는 행은 "행 없음" | 저장된 지 7일이 지난 원본 대부분 |

- 7일 유예는 파일이 저장된 시각부터 센다. DB가 잘못된 시점부터 세는 것이 아니므로, 오래된 원본은 보호받지 못한다.
- 이 작업은 api가 시작되자마자 한 번 돈다. 잘못된 DB로 띄우는 순간 지워진다.
- MySQL 데이터를 지울 때는 MinIO 데이터도 함께 지운다(`docker compose down -v`).

**남은 과제**

- 규칙이 실제로 지켜지는지는 이후의 리뷰와 작업에서 확인해야 한다.

---

## 판정이 사라지면 정상 파일이 `FAILED`로 끝나는 문제

worker가 보낸 판정이 api에 도착하지 못하면, 파일이 정상인데도 업로드가 `FAILED`가 되고 다시는 바뀌지 않던 문제. 판정 없이 10분이 지난 업로드의 검증 요청을 outbox에 다시 쓰도록 해서 해결했다.

### S — 상황

업로드 하나가 `READY`가 되려면 메시지가 두 번 오간다.

| 단계 | 하는 일 | 쓰는 곳 |
|---|---|---|
| 1 | api가 업로드 행(`PENDING`)과 검증 요청을 한 트랜잭션에 저장한다 | 테이블 `uploads`, `outbox_messages` |
| 2 | 릴레이(`OutboxRelay`)가 요청을 발행하고, 수신 확인을 받은 뒤 `published_at`을 채운다 | 큐 `upload.validation.requests` |
| 3 | worker가 요청을 받아 S3의 원본을 ffprobe로 검사하고, 판정을 발행한 뒤 요청을 ack 한다 | 큐 `upload.validation.results` |
| 4 | api가 판정을 받아 `uploads.status`를 `READY` 또는 `REJECTED`로 바꾼다 | 테이블 `uploads` |

**분석 (2026-12-04)**: outbox가 메시지를 잃는 경로가 있는지, 코드를 한 단계씩 따라가며 확인했다.

1~2단계(api → RabbitMQ)에서는 유실 경로를 찾지 못했다. 실패는 모두 "행이 안 보낸 상태(`published_at IS NULL`)로 남고, 릴레이가 다음 실행에 다시 보낸다"로 끝난다.

| 가정 | `OutboxRelay`에서 일어나는 일 | 결과 |
|---|---|---|
| RabbitMQ가 꺼져 있다 | `AmqpConnectException`을 잡고 그 실행을 멈춘다 | 행이 남는다. 지연 |
| 보낼 큐가 없다 | 브로커가 ack를 보내면서 메시지를 반송한다. `correlation.getReturned() != null`이라 예외를 던진다 | 행이 남는다. 지연 |
| 브로커가 nack를 보낸다 | `confirm.ack()`가 `false`라 예외를 던진다 | 행이 남는다. 재시도 |
| 수신 확인이 5초 안에 오지 않는다 | `TimeoutException`을 예외로 바꿔 던진다 | 행이 남는다. 다시 보내므로 중복될 수 있다 |
| 수신 확인을 받고 `published_at`을 쓰기 전에 api가 죽는다 | UPDATE가 실행되지 않는다 | 행이 남는다. 중복 1건 |
| 수신 확인을 받았는데 UPDATE가 실패한다(MySQL 장애) | 예외가 `relayPending` 밖으로 나간다 | 행이 남는다. 중복 |
| RabbitMQ가 재시작한다 | 큐는 durable, 메시지는 persistent이다 | 메시지가 남는다 |
| 정리 작업(`OutboxCleanup`)이 안 보낸 행을 지운다 | 삭제 조건이 `published_at < :cutoff`이고, `NULL`은 이 비교에서 참이 되지 않는다 | 일어나지 않는다 |

"큐가 없는데 보냄으로 표시되는 경우"는 따로 확인했다. 반송(return) 정보가 수신 확인(confirm)보다 늦게 붙으면 `getReturned()`가 `null`인 채로 검사를 통과하기 때문이다. spring-rabbit 4.2.0의 `PublisherCallbackChannelImpl` 바이트코드를 읽어 다음을 확인했다.

- 반송 처리: `handle(Return)` → `findConfirm` → `CorrelationData.setReturned`
- 수신 확인 처리: `doProcessAck` → `CorrelationData.getFuture().complete`
- 둘 다 콜백 안에서 바로 실행된다. 다른 스레드로 넘기지 않는다.

RabbitMQ는 `basic.return`을 `basic.ack`보다 먼저 보내므로, 반송 정보가 항상 먼저 붙는다. 실제 브로커로 도는 통합 테스트 `ApiApplicationTests.keepsAnOutboxMessageNoQueueAccepts`도 통과한다.

3~4단계(worker → api)는 outbox가 보장하는 구간이 아니다. 여기서 판정이 사라지는 경로가 세 가지 있다.

1. **worker가 판정을 보낼 때 수신 확인을 받지 않는다.** `UploadValidationRequestListener.onRequest`는 `rabbitTemplate.convertAndSend(UploadQueues.VALIDATION_RESULTS, result)`를 부르고 끝난다. worker의 `application.yaml`에는 `publisher-confirm-type`도 `template.mandatory`도 없다. `upload.validation.results` 큐가 없을 때 발행하면 브로커는 메시지를 버리고 worker는 예외를 받지 않는다. 메서드가 정상 종료하므로 요청은 ack 되어 큐에서 사라진다. RabbitMQ는 이미 있는 큐의 설정을 바꾸지 못해서 큐 선언을 바꿀 때는 큐를 지워야 하는데, api가 꺼져 있고 worker만 떠 있는 동안 `upload.validation.results`를 지우면 이 경로를 탄다.
2. **api가 판정을 DB에 쓰지 못한다.** MySQL이 꺼져 있으면 api의 리스너가 1, 2, 4, 8, 16초 간격으로 다섯 번 재시도한 뒤 판정을 거부하고, RabbitMQ가 그 판정을 `upload.validation.results.dlq`로 옮긴다. 이 큐를 읽는 소비자는 없다.
3. **메시지가 든 큐를 사람이 비우거나 지운다.**

세 경우 모두 api 쪽에 남는 상태가 같다.

| 곳 | 상태 |
|---|---|
| `uploads` | `status = 'PENDING'` |
| `outbox_messages` | 요청 행의 `published_at`이 채워져 있다. 릴레이는 `published_at IS NULL`인 행만 읽으므로 이 행을 다시 보내지 않는다 |
| `upload.validation.requests` | 0건. worker가 이미 ack 했다 |
| `upload.validation.results` | 0건 |

이 상태를 처리하는 것은 `PendingUploadTimeout`뿐이었다. 60초마다 "만든 지 10분이 지났는데 아직 `PENDING`인 업로드"를 `FAILED`로 바꾼다. 원인은 보지 않는다.

**재현 (2026-12-05)**: 고치기 전 코드(main, `0e1e862`)의 api와 worker를 jar로 띄웠다. RabbitMQ 4, MySQL 8.4, MinIO는 개발용 Compose와 포트가 다른 임시 컨테이너를 썼다. 기다리는 시간을 줄이려고 마감 시간을 10분에서 120초로, 검사 주기를 60초에서 5초로 바꿨다. 판정은 경로 3의 방법(큐 비우기)으로 없앴다. 경로 1과 2는 따로 재현하지 않았다. 시각은 업로드한 순간부터 센 초이고, 상태와 큐 건수는 2초마다 조회했다.

| 시각 | 한 일 | `uploads.status` | `…requests` | `…results` |
|---|---|---|---|---|
| 0초 | worker를 끈 채 3초짜리 WAV를 업로드했다 | `PENDING` | 1건 | 0건 |
| 1초 | api를 종료했다. 결과 큐를 읽는 소비자가 없어진다 | `PENDING` | 1건 | 0건 |
| 3초 | worker를 시작했다. worker 로그: `Upload cce7404d-… is valid` | `PENDING` | 0건 | 1건 |
| 4초 | `rabbitmqctl purge_queue upload.validation.results`로 판정을 지웠다 | `PENDING` | 0건 | 0건 |
| 9초 | api를 다시 시작했다 | `PENDING` | 0건 | 0건 |
| 122.9초 | api 로그: `Marked 1 upload(s) FAILED: still PENDING 120 seconds after they were created` | `FAILED` | 0건 | 0건 |
| 150초 | 관찰을 끝냈다 | `FAILED` | 0건 | 0건 |

- worker는 이 파일을 정상(`valid`)으로 판정했다. 그런데 업로드는 `FAILED`이고 실패 사유는 `The server did not finish checking the file in time.`이다.
- `outbox_messages`에 이 업로드의 행은 1개이고 `published_at`이 채워져 있다. 요청도 판정도 남아 있지 않으므로 이 업로드가 `READY`로 바뀔 길이 없다.
- 사용자는 같은 파일을 다시 올려야 한다.

### T — 과제

- 판정이 사라진 업로드가 사람 손을 거치지 않고 `READY` 또는 `REJECTED`에 도달하게 한다.
- 끝까지 응답이 없는 업로드는 전처럼 `FAILED`로 끝나게 한다. `PENDING`에 영원히 머무는 업로드가 생기면 안 된다.
- 기존 규칙을 지킨다. api는 MySQL에 쓰는 일과 함께 RabbitMQ에 직접 발행하지 않고 outbox를 거친다. worker는 DB에 접근하지 않는다.

### A — 행동

**1. 대안 검토.**

| 대안 | 막는 경로 | 판단 |
|---|---|---|
| worker가 판정을 보낼 때 수신 확인을 받는다 | 1 | 경로 2, 3이 그대로 남는다 |
| api가 `upload.validation.results.dlq`를 읽어 판정을 다시 반영한다 | 2 | 경로 1, 3이 그대로 남는다 |
| 릴레이가 이미 보낸 행을 다시 보낸다 | 1, 2, 3 | 릴레이는 `published_at IS NULL`인 행만 읽고 업로드 상태를 모른다. 어느 행을 다시 보낼지 정할 수 없다 |
| `PENDING`이 오래된 업로드의 검증 요청을 outbox에 새로 쓴다 | 1, 2, 3 | **선택** |

고른 방법은 원인을 구분하지 않으므로 세 경로를 모두 복구한다. 같은 요청이 두 번 처리되어도 결과가 같아서 가능하다.

- worker는 같은 파일에 같은 판정을 낸다. ffprobe가 파일과 무관한 이유로 강제 종료되면 판정을 내지 않고 재시도한다(아래 남은 과제의 마지막 항목).
- `UploadService.applyValidationResult`는 판정대로 상태를 덮어쓴다. 같은 판정을 두 번 적용해도 결과가 같다.
- `UploadService.markValidationFailed`(요청이 DLQ로 간 경우)는 상태가 `PENDING`일 때만 `FAILED`로 바꾼다.

**2. 설계.**

- 다시 보내는 주체는 릴레이가 아니라 `PendingUploadTimeout`이다. 업로드 상태를 아는 쪽이 새 요청 행을 쓰고, 릴레이는 그 행을 첫 요청과 똑같이 발행한다. `OutboxRelay`는 바꾸지 않았다.
- `uploads`에 `validation_requested_at`(마지막으로 검증을 요청한 시각) 컬럼을 더했다. 재요청 조건은 "`status`가 `PENDING`이고 `validation_requested_at`이 10분보다 오래됨"이다.
- 재요청 횟수를 세는 컬럼은 두지 않았다. 횟수의 상한은 기존 마감 시간이 맡는다. 마감 시간은 `created_at`부터 세므로, 요청은 0분, 10분, 20분에 나가고 30분에 `FAILED`가 된다.
- 한 번 실행할 때 `FAILED` 처리를 먼저 하고 재요청을 나중에 한다. 순서가 반대면 마감 시간이 지난 업로드에 요청을 한 번 더 쓴 직후 `FAILED`로 바꾸게 된다.

| 설정 (api의 `application.yaml`) | 값 | 뜻 |
|---|---|---|
| `upload.pending.request-again-after` | `10m` (새로 추가) | 마지막 요청 뒤 이만큼 지나도 `PENDING`이면 다시 요청한다 |
| `upload.pending.deadline` | `30m` (전에는 `10m`) | 만든 뒤 이만큼 지나도 `PENDING`이면 `FAILED`로 바꾼다 |
| `upload.pending.check-delay-ms` | `60000` (그대로) | 위 두 가지를 확인하는 주기 |

**3. 구현.**

마이그레이션 `V5__track_validation_requests.sql`. 이미 있던 행은 만들 때 한 번 요청한 것이므로 `created_at` 값으로 채운다.

```sql
ALTER TABLE uploads
    ADD COLUMN validation_requested_at DATETIME(6) NULL;

UPDATE uploads SET validation_requested_at = created_at;

ALTER TABLE uploads
    MODIFY COLUMN validation_requested_at DATETIME(6) NOT NULL;
```

`Upload` 생성자에 한 줄을 더했다. 첫 요청은 업로드 행과 같은 트랜잭션에서 쓰이므로 만든 시각이 곧 첫 요청 시각이다. `UploadService.upload`는 바꾸지 않았다.

```java
this.validationRequestedAt = createdAt;
```

`UploadRepository`에 메서드 두 개를 더했다.

```java
List<Upload> findByStatusAndValidationRequestedAtBefore(UploadStatus status, Instant cutoff);

@Transactional
@Modifying
@Query("update Upload u set u.validationRequestedAt = :requestedAt where u.id = :id")
int markValidationRequested(UUID id, Instant requestedAt);
```

`PendingUploadTimeout`은 타이머가 부르는 메서드 하나에서 두 가지를 차례로 한다.

```java
@Scheduled(fixedDelayString = "${upload.pending.check-delay-ms:60000}")
public void checkPendingUploads() {
    failOverdueUploads();        // created_at이 30분보다 오래된 PENDING → FAILED (전부터 있던 UPDATE)
    requestValidationAgain();    // 남은 PENDING 중 마지막 요청이 10분보다 오래된 것 → 새 요청
}

public int requestValidationAgain() {
    Instant now = Instant.now();
    List<Upload> waiting = uploadRepository.findByStatusAndValidationRequestedAtBefore(
            UploadStatus.PENDING, now.minus(requestAgainAfter));

    for (Upload upload : waiting) {
        transaction.executeWithoutResult(status -> {
            uploadRepository.markValidationRequested(upload.getId(), now);
            outbox.enqueue(UploadQueues.VALIDATION_REQUESTS, new UploadValidationRequest(
                    upload.getId(), UploadService.originalKey(upload.getId(), upload.getFormat())));
        });
    }
    // 이하 로그 출력과 반환
}
```

- 업로드 하나마다 트랜잭션 하나를 쓴다. 요청 시각의 UPDATE와 outbox 행의 INSERT가 함께 커밋되거나 함께 취소된다.
  - outbox 행만 저장되면, 다음 실행(60초 뒤)이 같은 업로드를 다시 찾아 요청을 또 쓴다.
  - 요청 시각만 바뀌면, 그 10분 동안 요청이 나가지 않는다.
- `OutboxService.enqueue`는 `Propagation.MANDATORY`라서, 이 트랜잭션 밖에서 부르면 예외가 난다.
- 새 요청의 내용은 첫 요청과 같다. 업로드 id와 원본 키 `originals/{id}.{확장자}`이다. worker는 첫 요청과 재요청을 구분하지 않는다.
- `markValidationRequested`는 컬럼 하나만 바꾸는 UPDATE이다. 엔티티를 읽어 `save`하면 모든 컬럼을 다시 쓴다. 그러면 조회한 뒤 저장하기 전에 판정이 반영되어 `READY`가 된 행을, 조회할 때의 `PENDING`으로 덮어쓴다.
- 조회와 UPDATE 사이에 판정이 도착하면 요청이 한 번 더 나간다. worker가 같은 판정을 다시 보내고 상태는 그대로다. 이 경우를 막는 조건은 넣지 않았다.

**4. 테스트.**

| 테스트 | 확인하는 것 |
|---|---|
| `PendingUploadTimeoutTests.asksAgainAboutPendingUploadsWhoseLastRequestIsOld` | 조회 기준 시각이 "지금 − 10분"이다. outbox에 `UploadValidationRequest(업로드 id, "originals/{id}.flac")`가 쓰인다. 요청 시각이 지금으로 바뀐다 |
| `PendingUploadTimeoutTests.givesUpOnOverdueUploadsBeforeAskingAgain` | `FAILED` 처리가 재요청 조회보다 먼저 실행된다 |
| `PendingUploadTimeoutTests.failsUploadsCreatedMoreThanTheDeadlineAgo` | 전부터 있던 테스트. 마감 기준만 30분으로 바꿨다 |
| `ApiApplicationTests.asksTheWorkerAgainAboutAnUploadStillPendingAfterItsLastRequest` | 실제 MySQL과 RabbitMQ로 돈다. 11분 전에 만든 `PENDING` 업로드를 DB에 직접 넣고 재요청을 실행한 뒤, `upload.validation.requests` 큐에서 그 업로드의 요청을 꺼내 확인한다. 방금 만든 `PENDING` 업로드와 11분 전에 만든 `READY` 업로드에는 outbox 행이 생기지 않는다 |

V5는 행이 이미 있는 테이블에 따로 적용해 보았다. `created_at`이 `2026-11-01 00:00:00.000000`인 행의 `validation_requested_at`이 같은 값으로 채워졌고, 컬럼은 `datetime(6) NOT NULL`이 되었다.

### R — 결과

같은 유실을 고친 코드로 다시 재현했다. 재요청 간격은 10분 대신 40초, 마감 시간은 30분 대신 120초, 검사 주기는 60초 대신 5초로 줄였다. 재요청과 `FAILED` 시각은 DB의 시각 컬럼과 api 로그에서 읽었다.

**판정이 사라진 경우** (S의 재현과 같은 순서)

| | 적용 전 | 적용 후 |
|---|---|---|
| 4초: 판정을 지운 직후 | `PENDING`, 큐 네 개 모두 0건 | `PENDING`, 큐 네 개 모두 0건 |
| 42.7초 | `PENDING` | 재요청. api 로그: `Asked the worker again to check 1 upload(s): still PENDING 40 seconds after the last request` |
| 43초 | `PENDING` | `READY` |
| 122.9초 | `FAILED` | `READY` |
| 이 업로드의 `outbox_messages` 행 | 1개 | 2개 (업로드 0.01초 뒤, 42.7초 뒤에 생성) |
| 최종 상태 | `FAILED`, 실패 사유 `The server did not finish checking the file in time.` | `READY`, 실패 사유 `NULL` |

**끝까지 응답이 없는 경우** (worker를 끈 채 업로드)

| 시각 | 일어난 일 | `uploads.status` | `upload.validation.requests` |
|---|---|---|---|
| 0초 | 업로드. 첫 요청(outbox 행 3)이 0.8초 뒤 발행됐다 | `PENDING` | 1건 |
| 43.8초 | 재요청(outbox 행 4) | `PENDING` | 2건 |
| 84.0초 | 재요청(outbox 행 5) | `PENDING` | 3건 |
| 124.2초 | api 로그: `Marked 1 upload(s) FAILED: still PENDING 120 seconds after they were created` | `FAILED` | 3건 |
| 128초 | worker를 시작했다. 밀린 요청 3건을 모두 검사했다(worker 로그에 `is valid` 3번) | `READY` | 0건 |

- 요청은 세 번으로 끝났다. 마감 뒤에는 더 나가지 않았다.
- 재요청 시각이 40초, 80초가 아니라 43.8초, 84.0초인 것은 검사 주기가 5초이기 때문이다. 기본 설정에서는 60초까지 늦을 수 있다.
- `FAILED` 뒤에 도착한 판정이 상태를 `READY`로 바꿨다. 이것은 전부터 있던 동작이다. 판정은 현재 상태와 관계없이 반영된다.
- worker는 같은 파일을 세 번 검사했다. 판정 세 건이 모두 `valid`라서 상태는 처음 정해진 뒤 바뀌지 않았다.

api 테스트는 54개에서 57개가 되었고 모두 통과한다.

**대가**

- `FAILED`까지 걸리는 시간이 10분에서 30분으로 늘었다.
- worker가 10분 넘게 밀리거나 꺼져 있으면 같은 업로드를 최대 세 번 검사한다. 검사 한 번은 원본을 S3에서 내려받는 일을 포함한다. 1GB 원본이면 내려받기가 세 번이다.
- RabbitMQ가 10분 넘게 꺼져 있어도 같은 일이 생긴다. 재요청은 앞선 요청이 `outbox_messages`에 아직 안 보낸 행(`published_at IS NULL`)으로 남아 있는지 보지 않는다. 그래서 10분, 20분에 요청 행이 하나씩 더 쓰이고, 브로커가 돌아오면 릴레이가 세 행을 모두 발행한다. 이 경우는 재현하지 않았고 코드에서 읽어 낸 것이다.

**남은 과제**

- worker는 여전히 수신 확인 없이 판정을 보낸다. 판정이 사라지면 복구는 되지만 재요청 간격(10분)만큼 늦는다.
- 재요청은 "검증이 느린 것"과 "메시지가 사라진 것"을 구분하지 못한다. 위의 중복 검사가 그 결과다.
- api를 여러 대 띄우면 재요청도 중복된다. `PendingUploadTimeout`의 조회에는 잠금이 없어서, 두 인스턴스가 같은 업로드를 읽고 각자 요청을 쓴다. api 스케일 아웃은 지금 급한 일이 아니어서 api를 한 대로 고정해 운영한다(2026-12-08 결정). 한 대에서는 이 중복이 생기지 않으므로 지금은 고치지 않는다.
- 분석에서 찾은 릴레이의 중복 전송은 고치지 않았다. 릴레이는 수신 확인을 5초(`CONFIRM_TIMEOUT_SECONDS`) 안에 받지 못하면 그 행을 안 보낸 것으로 두고, 1초(`outbox.relay.fixed-delay-ms`) 뒤의 다음 실행에서 다시 보낸다. 밀린 행이 1개이고 브로커가 수신 확인을 계속 미루면, 약 6초마다 같은 메시지를 한 번씩 더 보낸다. 10분이면 약 100번이다. 유실이 아니라 중복이다. 이 상황은 재현하지 않았고 코드에서 읽어 낸 것이다.
- worker의 `AudioProbe.probe`는 ffprobe의 종료 코드가 0이 아니면 이유와 관계없이 "읽을 수 없는 파일"로 보고, 판정은 `REJECTED`(`The file could not be read as audio.`)가 된다. ffprobe가 파일과 무관한 이유로 죽어도(예: 운영체제가 프로세스를 강제 종료) 같은 판정이 나온다. `UploadService.applyValidationResult`는 현재 상태를 보지 않고 판정을 덮어쓰므로, 재요청으로 같은 업로드를 다시 검사하다가 이 일이 생기면 이미 `READY`인 업로드가 `REJECTED`로 바뀐다. `AudioProbe`의 이 동작은 재요청 이전부터 있었고, 첫 검사에서 생기면 정상 파일이 바로 `REJECTED`가 된다. PR 리뷰에서 나온 지적이다.
  → 해결했다. 두 경우는 종료 코드로 구분된다. ffprobe가 파일을 읽고 이해하지 못하면 1로 끝난다(텍스트 파일, `RIFF`+4바이트+`WAVE` 뒤가 쓰레기인 파일, `fLaC` 뒤가 쓰레기인 파일 모두 1). 시그널로 강제 종료되면 Java의 `Process.exitValue()`가 128 + 시그널 번호를 돌려준다(SIGKILL 137, SIGSEGV 139, SIGTERM 143). 그래서 `AudioProbe.probe`는 1이면 지금처럼 `Optional.empty()`(→ `REJECTED`)를 돌려주고, 그 밖의 0이 아닌 값이면 `IllegalStateException("ffprobe stopped with exit code 137 before it judged the file")`을 던진다. 예외는 기존 재시도 경로를 탄다: worker 리스너가 1, 2, 4, 8, 16초 간격으로 다시 검사하고, 끝내 실패하면 요청이 `upload.validation.requests.dlq`로 가고, api가 업로드를 `FAILED`로 바꾼다. `FAILED`로 바꾸는 `markValidationFailed`는 상태가 `PENDING`일 때만 바꾸므로, 이미 `READY`인 업로드는 그대로 남는다.
  재현(2026-12-05): 임시 컨테이너에 api와 worker를 띄우고, worker의 `PATH` 맨 앞에 가짜 `ffprobe`를 두었다. 가짜는 처음 N번은 `kill -KILL $$`로 스스로 죽고, 그 뒤로는 진짜 ffprobe를 실행한다. 시간은 업로드부터 상태가 `PENDING`에서 바뀔 때까지다.

  | 경우 | 고치기 전 | 고친 뒤 |
  |---|---|---|
  | 정상 3초 WAV, ffprobe 1번 강제 종료 | 1.3초에 `REJECTED`(`The file could not be read as audio.`), ffprobe 호출 1번 | 2.5초에 `READY`, ffprobe 호출 2번 |
  | 정상 3초 WAV, ffprobe 매번 강제 종료 | 1.2초에 `REJECTED`, 호출 1번 | 32.8초에 `FAILED`(`The server could not finish checking the file.`), 호출 6번. worker 로그: `Retries exhausted for message` |
  | 헤더만 맞는 손상 WAV, 강제 종료 없음 | 0.6초에 `REJECTED`, 호출 1번 | 0.6초에 `REJECTED`, 호출 1번 |

  남은 점: 종료 코드 1은 잘못된 옵션이나 없는 파일 같은 ffprobe 자신의 오류에도 나온다. 명령은 코드에 고정되어 있고 파일은 검사 직전에 내려받으므로 실제 입력으로는 생기지 않아, 따로 처리하지 않았다. 재시도마다 원본을 S3에서 다시 내려받는다(최대 6번).
  종료 코드만으로 가려낼 수 없는 경우가 두 가지 남는다. PR #20 리뷰에서 나온 지적이고, 둘 다 재현하지 않았다.
  - ffprobe 안에서 메모리 할당이 실패하면 ffprobe가 스스로 오류를 내고 1로 끝난다. ffprobe는 오류가 나면 종류와 관계없이 1을 돌려주기 때문이다. 운영체제가 프로세스를 죽이기 전에 할당이 먼저 실패하면, 정상 파일이 여전히 `REJECTED`가 된다. macOS는 `ulimit -v`로 메모리 상한을 걸 수 없어 확인하지 못했다.
    → 같은 업로드를 다시 검사해 통과 판정이 하나라도 오면 `READY`가 되고 변환이 시작되도록 고쳤다. 이미 `READY`인 업로드는 뒤에 온 거부 판정으로 바뀌지 않는다([판정 순서에 따라 변환이 빠지거나 두 번 시작되는 문제](#판정-순서에-따라-변환이-빠지거나-두-번-시작되는-문제)). 검사가 한 번뿐이면 여전히 `REJECTED`로 끝난다.
  - 반대로 파일 때문에 ffprobe가 충돌하면(SIGSEGV 139, SIGABRT 134) 파일 문제인데도 판정 없이 재시도한다. 같은 파일로 6번 충돌한 뒤 약 31초 만에 `FAILED`가 되고, 사용자에게는 서버 문제로 보인다. 이런 파일은 ffprobe의 버그를 건드리는 파일이고, 이 프로젝트에서 찾은 것은 없다.

---

## 판정 순서에 따라 변환이 빠지거나 두 번 시작되는 문제

한 업로드에 검증 판정이 여러 개 오면, 오는 순서에 따라 변환 요청이 빠지거나 두 번 생기던 문제. 업로드가 한 번 `READY`가 되면 다시 바뀌지 않게 하고, 검사 포기(`FAILED`) 처리를 조건부 UPDATE 한 문장으로 바꿔서 해결했다.

### S — 상황

PR #21에서 `UploadService.applyValidationResult`는 통과 판정을 받으면 한 트랜잭션에 세 가지를 저장한다. 업로드 상태 `READY`, `transcode_jobs` 행, `transcode.requests` 큐로 보낼 outbox 행이다. 변환은 바꾸기 전 상태가 `PENDING` 또는 `FAILED`일 때만 시작했다. 같은 통과 판정이 두 번 와도 작업이 두 번 생기지 않게 하려는 조건이었다.

같은 업로드에 검증 요청이 여러 개 생기는 길은 두 가지다.

- worker가 10분 넘게 밀리면 `PendingUploadTimeout`이 요청을 다시 쓴다.
- outbox 릴레이는 같은 요청을 두 번 보낼 수 있다.

요청마다 판정이 하나씩 오고, PR #21 리뷰에서 두 가지 문제가 나왔다. 다시 따져 보니 세 번째도 있었다.

**문제 1. 거부 뒤의 통과가 변환을 시작하지 않는다.**

1. 업로드 `u-1`이 밀려서 요청 R1, R2가 나간다.
2. R1을 검사하던 ffprobe가 메모리 할당에 실패해 종료 코드 1로 끝난다. `AudioProbe`는 1을 "읽을 수 없는 파일"로 보므로 판정은 `REJECTED`(`The file could not be read as audio.`)다. 이 한계는 [위 항목](#판정이-사라지면-정상-파일이-failed로-끝나는-문제)의 남은 과제에 적었고, 재현하지는 못했다.
3. R2의 판정은 통과다. `Upload.markReady`는 상태를 가리지 않고 `READY`로 바꾸지만, 바꾸기 전 상태가 `REJECTED`라서 변환 조건에 맞지 않는다.
4. 결과: `READY`인데 `transcode_jobs` 행도 변환 요청도 없다. 이 업로드를 다시 처리하는 경로가 없어서 HLS가 영영 만들어지지 않는다.

**문제 2. 통과 뒤의 거부가 `READY`를 덮는다.** 문제 1과 순서만 반대다. R1이 통과해 작업 J1이 생긴 뒤 R2가 메모리 할당 실패로 거부되면, `applyValidationResult`가 현재 상태를 보지 않고 `REJECTED`로 덮어쓴다. J1은 HLS를 만드는데 업로드는 거부된 것으로 보인다. 덮어쓰기 자체는 PR #21 전부터 있었고, #21이 작업을 붙이면서 서로 모순된 상태가 되었다.

**문제 3. 검사 포기 처리가 `READY`를 `FAILED`로 덮고, 작업이 두 번 생긴다.** worker가 S3 오류로 재시도를 다 쓰면 요청이 `upload.validation.requests.dlq`로 가고, `UploadValidationFailureListener`가 `UploadService.markValidationFailed`를 부른다. 이 메서드는 트랜잭션 없이 `findById`로 행을 읽고, `PENDING`이면 `fail`을 부른 뒤 `save`로 행 전체를 다시 썼다. 판정 리스너(`upload.validation.results`)와 이 리스너는 서로 다른 스레드에서 돈다.

| 순서 | DLQ 리스너 | 판정 리스너 | `uploads.status` |
|---|---|---|---|
| 1 | 요청 A의 포기 메시지를 받음 | | `PENDING` |
| 2 | `findById`로 `PENDING`을 읽음 | | `PENDING` |
| 3 | | 요청 B의 통과 판정으로 `READY`와 작업 J1을 커밋 | `READY` |
| 4 | 읽어 둔 `PENDING`을 근거로 `FAILED`를 `save` | | `FAILED` |
| 5 | | 요청 C의 통과 판정. 바꾸기 전이 `FAILED`라서 작업 J2를 또 만든다 | `READY` |

- 4에서 5 사이에 업로드는 `FAILED`(`The server could not finish checking the file.`)로 보이지만, J1은 변환 중이다.
- 5에서 같은 원본을 두 번 변환한다.
- 이것이 lost update다. 두 쪽이 같은 행을 읽고 각자 고쳐 저장하면, 나중에 저장한 쪽이 그 사이에 커밋된 변경을 지운다.
- 2와 3이 몇 밀리초 안에 겹쳐야 하므로 평소에는 잘 일어나지 않는다. worker가 요청을 하나씩 처리하므로 A의 포기와 B의 판정은 보통 수십 초 떨어져 도착한다. 일어나기 쉬운 경우는 api가 꺼져 있다 켜질 때다. 두 큐에 쌓인 메시지를 두 리스너가 같은 순간에 처리하기 시작한다. 재현하지는 않았고 코드에서 읽어 낸 것이다.
- [위 항목](#판정이-사라지면-정상-파일이-failed로-끝나는-문제)의 `markValidationRequested`를 컬럼 하나만 바꾸는 UPDATE로 만든 것과 같은 이유의 문제다. 그때는 `markValidationFailed`에 같은 기준을 적용하지 않았다.

### T — 과제

- 판정이 어떤 순서로 와도 업로드 하나에 변환 작업은 하나만 생기게 한다.
- 통과 판정이 한 번이라도 오면 업로드가 `READY`로 끝나고 변환이 시작되게 한다.
- 검사 포기 처리가 이미 반영된 판정을 덮어쓰지 않게 한다.

### A — 행동

**1. 대안 비교.** 리뷰에서 세 가지가 나왔고, 다시 따지면서 네 번째(D)를 찾았다.

| 안 | 내용 | 문제 1 | 문제 2 | 문제 3 |
|---|---|---|---|---|
| A | 변환 조건을 "이 업로드에 작업이 아직 없음"으로 (`existsByUploadId` 조회) | 고침 | 그대로 | 중복 작업은 막지만 잘못된 `FAILED` 표시는 남음 |
| B | 변환 조건에 `REJECTED`만 추가 | 고침 | 그대로. `READY` → `REJECTED` → `READY`에서 작업이 두 번 생김 | 그대로 |
| C | `markValidationFailed`를 조건부 UPDATE로 | 그대로 | 그대로 | 고침 |
| D | `READY`는 되돌리지 않고, `READY`가 아닌 상태에서 통과하면 변환 시작 | 고침 | 고침 | C와 함께 쓰면 고침 |

D와 C를 골랐다.

- A로 문제 2까지 막으려면 결국 "`READY`면 거부 판정을 무시"를 따로 넣어야 한다. 그러면 D와 같아지고 작업 조회는 필요가 없어진다.
- `TranscodeJobService.start`에 "작업이 있으면 시작하지 않음"을 넣는 방법도 맞지 않다. 출력 경로 `hls/{uploadId}/{jobId}/`와 PR #23의 "가장 최근 작업" 조회는 업로드 하나에 작업이 여러 개일 수 있다는 전제다. 나중에 재변환 기능을 넣을 때 그 검사가 방해가 된다.
- D는 새 조회를 쓰지 않아서, `TranscodeJobRepository`를 바꾸는 PR #23과 부딪히지 않는다.

**2. 통과가 거부를 이기는 근거.** 같은 파일을 두 번 검사해 결과가 다르면 둘 중 하나는 틀렸다. 통과는 ffprobe가 파일을 실제로 읽었다는 뜻이라 틀릴 수 없다. 거부는 메모리 할당 실패처럼 파일과 무관한 이유로도 나온다. 그래서 통과를 믿는다.

**3. `READY`에서 나가는 길이 없음을 확인.** 업로드 상태를 바꾸는 코드를 모두 확인했다.

| 코드 | 바꾸는 것 |
|---|---|
| `UploadService.applyValidationResult` | 고친 뒤: `READY`면 아무것도 바꾸지 않는다 |
| `UploadService.markValidationFailed` → `UploadRepository.failIfPending` | 고친 뒤: `PENDING`만 `FAILED`로 |
| `UploadRepository.failPendingCreatedBefore` (마감) | `PENDING`만 `FAILED`로 |
| `UploadRepository.markValidationRequested` | 상태는 건드리지 않음 (요청 시각만) |
| `UploadRepository.markOriginalDeleted` | 상태는 건드리지 않음 (원본 삭제 시각만) |

`READY`에서 나가는 길이 없으므로 업로드는 `READY`로 한 번만 들어가고, 작업도 한 번만 생긴다.

**4. 구현 (D).** `applyValidationResult`는 맨 앞에서 `READY`를 걸러 낸다. 그 뒤의 통과는 이제 조건 없이 변환을 시작한다. `startsTranscoding` 변수는 없어졌다.

```java
Upload upload = found.get();
if (upload.getStatus() == UploadStatus.READY) {
    log.info("Upload {} is already READY, so the {} verdict is ignored",
            upload.getId(), result.valid() ? "passing" : "rejecting");
    return;
}

if (!result.valid()) {
    upload.reject(result.reason());
    uploadRepository.save(upload);
    return;
}

upload.markReady();
uploadRepository.save(upload);
transcodeJobService.start(upload);
```

- `READY` 확인은 행을 읽은 결과로 한다. 판정은 `upload.validation.results` 리스너 한 스레드가 하나씩 처리하고(동시성 설정이 없어 기본값 1), `READY`를 쓰는 곳은 이 메서드뿐이다. 그래서 읽은 뒤에 다른 쪽이 `READY`를 쓰는 경우는 없다.
- `PENDING`, `FAILED`, `REJECTED`에서의 통과는 모두 변환을 시작한다. `FAILED`에서의 거부는 전처럼 `REJECTED`가 된다.

**5. 구현 (C).** `UploadRepository`에 조건부 UPDATE를 추가했다. 마감 처리(`failPendingCreatedBefore`)와 같은 방식이다.

```java
@Transactional
@Modifying
@Query("""
        update Upload u
        set u.status = io.github.yoonki1207.floflow.api.domain.UploadStatus.FAILED,
            u.failureReason = :reason
        where u.id = :id
          and u.status = io.github.yoonki1207.floflow.api.domain.UploadStatus.PENDING
        """)
int failIfPending(UUID id, String reason);
```

- 상태 확인과 변경이 SQL 한 문장이다. 판정 트랜잭션이 이미 `READY`로 커밋했으면 조건에 맞지 않아 0행이 바뀐다.
- 판정 트랜잭션이 행을 고쳤지만 아직 커밋하지 않았으면, MySQL의 UPDATE는 그 행의 잠금이 풀릴 때까지 기다린 뒤 커밋된 최신 값으로 조건을 다시 본다.
- 반대로 이 UPDATE가 먼저 커밋되면 판정이 `FAILED`를 `READY`로 바꾸고 작업을 만든다. 작업은 하나다.
- `markValidationFailed`는 이 메서드를 한 번 부르고, 0이 돌아오면 `Upload {id} is unknown or no longer PENDING, so the failed check is ignored`를 남긴다. 없는 업로드와 이미 판정이 난 업로드는 로그에서 구분하지 않는다.

**6. 테스트.**

| 테스트 | 확인하는 것 |
|---|---|
| `UploadServiceTests.aPassingVerdictReplacesRejectedAndStartsTranscoding` | `REJECTED`에서 통과하면 `READY`가 되고 변환이 시작된다 (문제 1) |
| `UploadServiceTests.ignoresARejectionThatArrivesAfterTheUploadPassed` | `READY`에 온 거부는 상태를 바꾸지 않고 저장도 하지 않는다 (문제 2) |
| `UploadServiceTests.marksAPendingUploadFailedWhenTheWorkerGivesUp` | 고쳐 씀. 업로드를 읽지 않고 `failIfPending(id, 사유)`를 부른다. 원래의 `keepsAVerdictThatAlreadyArrived`, `ignoresAFailedCheckForAnUnknownUpload`는 가짜 저장소로는 확인할 것이 없어 지웠고, 아래 통합 테스트로 옮겼다 |
| `ApiApplicationTests.startsOneTranscodeJobPerUploadWhateverOrderItsVerdictsArriveIn` | 실제 MySQL에서 거부 → 통과 → 거부, 통과 → 거부 → 통과 순서로 판정을 반영한다. 두 업로드 모두 `READY`이고 `transcode_jobs` 행이 1개다 |
| `ApiApplicationTests.leavesAnUploadThatHasAVerdictAloneWhenItsRequestIsDeadLettered` | 실제 MySQL에서 `READY`, `REJECTED`, 없는 업로드에 `markValidationFailed`를 부른다. 상태와 사유가 그대로다 |

`UploadService`만 고치기 전으로 되돌리고 `UploadServiceTests` 전체와 `startsOneTranscodeJobPerUploadWhateverOrderItsVerdictsArriveIn`을 돌리면, 새로 쓰거나 고쳐 쓴 테스트 4개가 실패한다. 단위 테스트 3개와 통합 테스트 1개다.

### R — 결과

**재현 (2026-12-06)**: Compose로 RabbitMQ, MySQL, MinIO를 띄우고 api만 실행했다(worker 없음). 파일을 업로드한 뒤, worker 대신 RabbitMQ 관리 API로 `upload.validation.results`에 판정 메시지를 1초 간격으로 직접 넣었다. 상태는 `GET /api/v1/uploads/{id}`로, 작업 수는 `transcode_jobs`에서 읽었다.

| 판정 순서 | 고치기 전 | 고친 뒤 |
|---|---|---|
| 거부 → 통과 (문제 1) | `READY`, 작업 0개 | `READY`, 작업 1개 |
| 통과 → 거부 (문제 2) | `REJECTED`(`The file could not be read as audio.`), 작업 1개 | `READY`, 작업 1개. api 로그: `Upload b0b68529-… is already READY, so the rejecting verdict is ignored` |
| 통과 → 거부 → 통과 | `READY`, 작업 1개 | `READY`, 작업 1개. 거부와 두 번째 통과 모두 무시됐다 |
| 통과 → `upload.validation.requests.dlq`에 그 업로드의 요청 | `READY`, 작업 1개 | `READY`, 작업 1개. api 로그: `Upload f4d0c2ff-… is unknown or no longer PENDING, so the failed check is ignored` |

- 마지막 줄은 고치기 전에도 결과가 같다. 이 재현에서는 포기 메시지가 판정보다 늦게 와서, 문제 3의 경합(조회와 저장 사이에 판정이 커밋되는 경우)이 생기지 않기 때문이다. 경합은 밀리초 단위라 재현하지 않았다. C는 조회와 저장을 SQL 한 문장으로 합쳐 그 틈을 없애는 방식으로 막는다.
- api 테스트는 62개에서 64개가 되었고 모두 통과한다.

**대가**

- 통과 판정 뒤에 오는 거부는 이제 아무 흔적 없이 무시된다(로그 한 줄만 남는다). 같은 파일에서 결과가 갈렸다는 것은 ffprobe가 파일과 무관한 이유로 실패했다는 신호인데, 그것을 모아 보는 곳은 없다.
- 업로드 상태를 바꾸는 코드를 새로 넣을 때는 `READY`에서 나가는 길을 만들지 않아야 한다. 만들면 "`READY`가 될 때마다 변환 시작"이 다시 중복 작업으로 이어진다. 관리자가 다시 검사하게 하는 기능을 넣는다면 이 규칙부터 다시 정해야 한다.

**남은 과제**

- 검사가 한 번뿐인 업로드는 여전히 ffprobe의 메모리 할당 실패로 `REJECTED`가 될 수 있다. 이번 수정은 두 번째 검사가 있을 때만 도움이 된다.
- 고치기 전 코드에서 같은 경로로 이미 생긴 데이터(작업 없는 `READY`, 작업 있는 `REJECTED`나 `FAILED`)는 고치지 않는다. 이번 수정은 앞으로 들어오는 판정에만 적용된다.
