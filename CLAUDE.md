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
