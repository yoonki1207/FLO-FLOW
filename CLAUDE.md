# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Projects

The repo root covers the whole FLO-FLOW effort. Each project gets its own folder under `src/`, with its build files and config inside that folder.

### `src/transcoder/`: transcoding mini project

The goal is a small pipeline: upload an audio file, pass a job through a queue, transcode it with FFmpeg into several AAC bitrates and HLS segments, store the results in S3, and report job status.

Stack: Java 21, Spring Boot 4.2, Gradle with the Groovy DSL (use the wrapper; Gradle is not installed globally), RabbitMQ 4, MySQL 8.4, MinIO for the S3 API, Testcontainers, Prometheus and Grafana for metrics.

Modules:

- `common` is a plain Java library shared by the apps. It holds the queue names and the message types sent over them.
- `api` is a Spring Boot app on port 8080 for the HTTP API. It owns the database: the schema lives in Flyway migrations in `api/src/main/resources/db/migration`, and only `api` reads or writes MySQL.
- `worker` is a Spring Boot app on port 8081 that takes work off the queue and checks stored uploads with FFmpeg tools. It has no database access. It reports results back to `api` over the queue, which keeps the app that parses untrusted files away from the database credentials.
- `transcode-worker` is a Spring Boot app on port 8082 that takes work off the queue and transcodes stored originals with FFmpeg into AAC at several bitrates, as HLS. It is separate from `worker` so that transcoding, which is heavy on CPU, can be scaled on its own. Like `worker`, it has no database access and reports results back to `api` over the queue.

`api` never publishes to RabbitMQ directly when it also writes to MySQL. It records the message with `OutboxService.enqueue` in the same transaction as its database changes, and `OutboxRelay` publishes it, marking it sent only after the broker confirms it. Consumers must therefore tolerate the same message arriving twice.

Inside each app, packages are split by layer: `controller`, `listener` for queue message handlers, `service`, `repository`, `domain` for entities and their value types, `dto` for request and response types, and `config` for Spring configuration classes. Create a layer's package when its first class arrives, not before. Tests mirror the package of the class they test.

Run these from `src/transcoder`:

- `docker compose up -d --wait` starts RabbitMQ, MySQL, MinIO, Prometheus, and Grafana. `docker compose down` stops them and keeps the data; add `-v` to delete the data too.
- `./gradlew build` compiles everything and runs all tests. The tests use Testcontainers, so Docker must be running. `worker`, `transcode-worker`, and their tests run `ffmpeg` and `ffprobe`, so FFmpeg must be installed and on the PATH.
- `./gradlew :api:test --tests 'io.github.yoonki1207.floflow.api.ApiApplicationTests'` runs one test class. Append `.methodName` to run one test.
- `./gradlew :api:bootRun`, `./gradlew :worker:bootRun`, and `./gradlew :transcode-worker:bootRun` run an app against the Compose infrastructure.
- `curl localhost:8080/actuator/health` (api), `curl localhost:8081/actuator/health` (worker), and `curl localhost:8082/actuator/health` (transcode-worker) show whether each app reaches its infrastructure.
- Prometheus reads each app's `/actuator/prometheus` and RabbitMQ's per-queue metrics; its config and Grafana's data source and dashboards live in `observability/`. `localhost:9091/targets` shows whether Prometheus reaches each one, and Grafana at `localhost:3001` shows the dashboards.
- `samples/ingest/deliver.sh` registers two sample distributors with a running api and sends it the sample release deliveries in that folder. It needs `ffmpeg`, `curl`, and `jq`.
- `samples/ingest/drop.sh` registers a sample distributor with a running api and uploads a sample batch to the `ingest` bucket as that distributor. It needs the same tools plus `openssl` and `docker`. `STORAGE=aws API=http://<load balancer>` runs it against the AWS deployment instead.
- `scripts/add-distributor-account.sh <distributor id>` gives a distributor a MinIO account that may upload only below its own folder of the `ingest` bucket, and prints the account's secret key once. `scripts/add-distributor-account-aws.sh` does the same with an IAM user on AWS.

MinIO sends bucket events to RabbitMQ, as set by the `MINIO_NOTIFY_AMQP_*` variables in `compose.yaml`. `api` tells MinIO at startup which events to send and does not start against a MinIO without those variables, so run `docker compose up -d --wait` again after `compose.yaml` changes; that recreates the container and keeps its data.

AWS deployment (EKS Auto Mode, RDS, S3, SQS, ECR, with RabbitMQ inside the cluster) lives in `deploy/`: Terraform in `deploy/terraform`, Kubernetes files in `deploy/k8s`.

- `deploy/up.sh` creates or updates the AWS resources, builds and pushes the four images, and applies the Kubernetes files. `deploy/down.sh` deletes everything again but the two S3 buckets, which `up.sh` makes when they are missing and which keep their files for the next run, and one snapshot of the database, which `up.sh` makes the next database from; it asks once before deleting anything. Both pass extra arguments to Terraform, such as `-auto-approve`. AWS charges by the hour while the resources exist, so ask before running `up.sh`, and remind the user to run `down.sh` when testing is done.
- Terraform keeps its record of what it made in `deploy/terraform/terraform.tfstate`, which is not in git and so exists only in the worktree `up.sh` ran in. Run `down.sh` there, and before that worktree is removed; without the record nothing can delete the resources but the AWS console.
- They need the AWS CLI signed in with `aws login` (the user does that; `~/.aws` is off limits), `terraform` (1.17, installed from HashiCorp's release into `~/.local/bin` because Homebrew refuses with the current Command Line Tools), `docker`, `kubectl`, and `envsubst`.
- `KUBECONFIG=deploy/kubeconfig kubectl -n transcoder get pods` reaches the cluster. The cluster's API and the load balancer accept only the address `up.sh` ran from; run `up.sh` again after that address changes.
- On AWS, S3 sends the `ingest` bucket's events to an SQS queue, not to RabbitMQ, and `IngestBucketEventSqsListener` receives them. It runs only when `ingest.events-queue-url` is set.
- On AWS, KEDA (installed by `up.sh`) sets how many transcode-workers run, from the `transcode.requests` queue (`deploy/k8s/autoscaling.yaml`). It undoes `kubectl scale` on that Deployment; to run a fixed number, set the ScaledObject's `minReplicaCount` and `maxReplicaCount` to it.

RabbitMQ cannot change the settings of a queue that already exists. After a change to a queue declaration, an app fails to start with `PRECONDITION_FAILED - inequivalent arg`. Delete that queue in the management UI (check it is empty first), then start the apps again; they recreate it. Every app that uses a queue declares it, and those declarations must be identical. The same holds for the one exchange with a name, `ingest.bucket.events`: MinIO declares it too, from the variables above, so they and `RabbitConfig` must agree. The management UI's message counts lag by a few seconds, so use "Get messages" on a queue to see what is really there.

There is no lint step yet.

Local ports:

| Service | Host port |
|---|---|
| api | 8080 |
| worker | 8081 |
| transcode-worker | 8082 |
| RabbitMQ | 5672 (AMQP), 15672 (management UI) |
| MySQL | 3307, because a local MySQL already uses 3306 |
| MinIO | 9000 (S3 API), 9001 (web console) |
| Prometheus | 9091, because another local project already uses 9090 |
| Grafana | 3001, because another local project already uses 3000 |
| frontend (Vite dev server) | 5173 |

Local accounts and passwords are throwaway defaults written in `compose.yaml` and each `application.yaml`, and listed in `env.example`. Docker Compose also reads an env file next to `compose.yaml` if the user creates one; the Secrets rules below still apply to it.

### `src/frontend/`: web client for the transcoder

A browser app that calls the transcoder's `api` over HTTP.

Stack: TypeScript, React 19, Vite 8, React Router 8, TanStack Query 5 for data from `api`, Tailwind CSS 4, Vitest with React Testing Library, ESLint, npm. TypeScript stays on 6.0 because `typescript-eslint` does not support 7 yet. Vitest stays on 4 because Vitest 5 does not support Node 25, which is the Node installed here.

- `src/api/` holds the functions that call `api` and the types of its responses. The types are written by hand to match the records in `api`'s `dto` package, so change both together.
- `src/pages/` holds one component per screen. The routes that map URLs to them are in `src/main.tsx`.
- `src/components/` holds what several screens share, such as the frame with the menu that surrounds every screen.
- A test sits next to the file it tests, as `<Name>.test.tsx`.
- During development the Vite dev server forwards every `/api` request to `api` on port 8080 (`server.proxy` in `vite.config.ts`). The browser only talks to the dev server, so `api` needs no CORS setup.

Run these from `src/frontend`:

- `npm install` installs the packages. Run it after cloning and whenever `package.json` changes.
- `npm run dev` serves the app at `localhost:5173`. Start `api` first, or every request fails.
- `npm test` runs the tests and keeps rerunning them on changes; `npm test -- --run` runs them once.
- `npm run lint` checks the code with ESLint. `npm run build` type-checks and writes the production bundle to `dist/`.

## Judging what can go wrong

This applies when writing code, when fixing it, and when reviewing a PR.

Before treating something as a problem, whether by adding a check, changing code, or asking for a fix, show two things:

1. How it happens: a path from a real input of the system, such as an HTTP request, an uploaded file, a queue message, a scheduled run, or an operator action. Find the code that produces that input. Showing that a function behaves oddly for some value is not enough; something must actually give it that value.
2. What it breaks: the wrong state, lost data, or error that a user or operator would end up with.

If either is missing, do not add code for it. Mention it to the user in a sentence if it seems worth knowing, and move on. A guard against a case the project's own code never produces only adds branches, comments, and tests that every reader has to understand.

Trust the project's own contracts. Data that only this project's code writes, in a format that code controls, can be assumed to have that format. Input from outside, such as request fields and the contents of uploaded files, must be checked.

Failures of the environment are real cases even when no code is wrong: a service that is down, a process that stops between two steps, a message delivered twice, a wrong setting, or a database that was emptied. Weigh these before cases that need the code to break its own rules.

In a PR review, block a merge only for a finding that shows both a path from a real input and its harm. Report the rest as notes and merge. "Nothing to fix" is a valid result. When code and its comment disagree but the code's behavior is harmless, correct the comment or leave it; do not add code to match it.

## Folder layout

- `src/` holds one folder per project. See Projects above.
- `docs/` holds plans and other project documents.
- `ref/` holds reference material. Large binaries (PDFs, images, video) belong in `.gitignore`, not in git history.
- `~/orca/projects/FLO-FLOW-tmp/` holds the user's notes and miscellany for this project. It is not a separate project, even though it sits next to the other projects in `~/orca/projects/`; it belongs to FLO-FLOW and has its own `CLAUDE.md` saying so. It sits outside the repo on purpose so every worktree sees the same notes and none are lost when a worktree is removed. It is the user's space: do not create, edit, move, or delete files there unless asked, and never treat it as disposable.

Empty folders are kept in git with a `.gitkeep` file. Delete it once the folder has real content.

## Workspace layout

Work happens in git worktrees. The primary checkout is at `~/orca/projects/FLO-FLOW` (branch `main`), and each task gets its own worktree under `~/orca/workspaces/FLO-FLOW/<name>` on a `yoonki1207/<topic>` branch. Run commands from inside the current worktree, not from the primary checkout.

## Secrets

Never read, print, copy, grep, or summarize secret files. These include:

- env files: `.env`, `.env.*`, `*.env`
- anything under a `secrets/` folder
- keys and certificates: `*.pem`, `*.key`, `*.p12`, `*.pfx`, `*.jks`, `*.keystore`, `id_rsa*`, `id_ecdsa*`, `id_ed25519*`
- credential files: `credentials.json`, `.netrc`, `.pgpass`
- credential folders in the home directory: `~/.ssh`, `~/.aws`, `~/.gnupg`, `~/.config/gh`, `~/.kube`, `~/.docker/config.json`, `~/.npmrc`

Do not dump environment variables either (`env`, `printenv`, `export -p`, or bare `set`).

This is enforced, not just asked. `.claude/settings.json` denies these paths to the file tools, and `.claude/hooks/secret-guard.sh` blocks Bash commands that name them. When something is blocked, do not try another tool, script, or path to get around it. If a task needs a secret value, ask the user.

- Name env templates `env.example`. `.env.example` matches the deny rules and can't be read.
- The guard matches command text, so any command that spells a secret file name is blocked, including a commit message. Write "env files" instead, and edit files such as `.gitignore` with the Edit tool rather than the shell.

If secret content ever appears anyway (in tool output, an error, or a `secret-guard` warning), stop and tell the user right away in a message:

1. which file or tool it came from
2. what kind of secret it is, never the value itself
3. that the secret should be rotated

Do not repeat the value or write it to a file, commit, or memory. The guard also shows the user an on-screen warning and a macOS notification when it detects a secret in tool output.
