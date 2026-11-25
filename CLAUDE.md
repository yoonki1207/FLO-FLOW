# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Current state

There is no source code, build system, or test suite yet, so there are no build, lint, or test commands to run.

Update this file once code lands. Add the real build, lint, and test commands (including how to run a single test) and a short overview of the architecture.

## Folder layout

- `src/` holds the project code.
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
