# Ilgaemi

[![CI](https://github.com/kitoha/Ilgaemi/actions/workflows/ci.yml/badge.svg)](https://github.com/kitoha/Ilgaemi/actions/workflows/ci.yml)
![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)
![Runs on macOS | Linux](https://img.shields.io/badge/runs%20on-macOS%20%7C%20Linux-blue)
![Status: early development](https://img.shields.io/badge/status-early%20development-orange)

**Ilgaemi** (일개미, Korean for *worker ant*) is a local director's desk for Claude Code. Your Claude sessions are the ants: they pick up tasks, do the work, and leave a short record of what they solved and how they checked it. You are the director: you see every ant at a glance, answer their questions, and approve only work that comes with evidence.

![Two real Claude Code sessions showing up, working and clocking out](docs/demo/m1-real-sessions.gif)

<sub>Two real Claude Code sessions, each on its own task branch, appear on the session screen, update live as they use tools, and move to "ended today" when they finish. Recorded during the first phase, so the screen looks older than it does today.</sub>

### A quick tour

![Home, sessions, task board, a verdict card, history and the live office](docs/demo/tour.gif)

<sub>One pass through every screen: the inbox with a question and a verified task waiting for a verdict, activity arriving live, the session list, the task board, a verdict card with its evidence, the history of state changes, and the live office. Recorded on a throwaway daemon with seeded tasks and replayed hooks, not on real Claude sessions.</sub>

## Phase 2: pick, answer, judge

![First run, home, a new task, an answered question, verdict cards and the daily summary](docs/demo/phase2.gif)

<sub>The second phase in about a minute and a half: set up a project on the first-run screen, watch activity arrive on the home screen, create a task from one line and copy its start command, answer a question, send one task back and approve another from its verdict card, then write the daily summary and open a direction check. Recorded on a throwaway daemon with seeded tasks and replayed hooks, not on real Claude sessions. The screen is in Korean.</sub>

What you do by hand is meant to be only picking, answering and judging. Ilgaemi still never merges or commits your code, and never runs Claude itself.

## Why

Running several Claude sessions at once is fast until you lose the thread.

- You stop knowing which session is doing what, and which one is waiting for you.
- The next session has no clean notes, so it re-reads the code from scratch.
- Reasons behind decisions are lost, so a new session walks back into an approach you already rejected.
- "Done" is just a claim. Nothing shows that the build and tests actually passed.

Ilgaemi's rule is simple: **an AI saying "it's done" is not evidence. Evidence is a passing verification run and the director's approval.**

## Features

- **One session, one ant.** Claude Code HTTP hooks report every session started with `ilgaemi start` to a local daemon. Each session is linked to its task and role, and the session screen updates live as it reads, edits and runs commands. No AI is used to judge status.
- **Tasks are Markdown.** Tasks live as plain files in your vault (`업무/T01-*.md`). The daemon reads them and edits only the lines it changes, so your notes and formatting stay intact. If you change a task in your editor, the daemon picks it up.
- **A real state machine.** Seven states (to do, question, waiting, in progress, blocked, review, done) with an explicit transition table. Finishing a task automatically releases the tasks waiting on it.
- **A verification gate.** When an ant tries to stop, Ilgaemi checks the task record and runs your fast verification command. If it fails, the ant is told to keep going. After `ilgaemi done`, the full verification runs in the background, and only a pass moves the task to review. Results are cached by working-tree hash, and a drop in the test count is flagged.
- **Briefings at clock-in.** When a session starts, it receives the project overview, its task, the work procedure (the checks before starting, when to `claim`, `ask` or `wait`, the record format and `ilgaemi done`), linked decisions and recent direction check reports, capped so they stay in context.
- **Guardrails.** A `PreToolUse` hook stops ants from reading the director's credentials, merging to `main`, editing `.env` files or editing tasks that are still waiting on a question.
- **A director's inbox.** Home shows what is waiting for you, longest first, next to an activity feed that turns hook events into one readable line each (files edited, commands run, commits, gate results). The task board groups the seven states into four columns, and you can approve or reject (with a reason) right from the card when the verified tree still matches.
- **A first-run screen.** Pick a project folder, choose where its documents go, confirm the check commands and pick the hook bundles. The first task drafts the project's direction document with you.
- **New tasks in one line.** Type a title and Ilgaemi creates the task document. Its start button copies the `ilgaemi start` command for that task.
- **Verdict cards.** A task waiting for review shows what was solved, what changed by module, the evidence (checks, tree hash, review) and what is left. You pick one of four verdicts: approve, reject, next task or fix the direction. Notes from a rejection or a direction fix go at the top of the next ant's briefing.
- **A reviewer ant.** With the gate bundle installed, the stop gate asks the ant to call a review subagent and leave its findings in the task document before finishing. The gate only checks that the review happened after the last code change; it does not judge the review itself.
- **Notifications and wrap-up.** macOS notifications tell you when a task has a question, is blocked or is waiting for review. A daily summary collects the day's verdicts, finished tasks and leftovers into a note, and a direction check creates a task to revisit the direction document.
- **A live pixel office.** Each project is a room, and only sessions linked to a task show up in it. Every role gets a character (a cat, a penguin or a shiba), drawn at a desk while its session works, with the latest tool call in a speech bubble. The bubble also says when an ant is waiting for your next prompt or has gone quiet for ten minutes, and ants waiting on your answer or verdict get an orange "!". Finished sessions walk to the break room.
- **Local and private.** The daemon listens on `127.0.0.1` only. Ants authenticate with a hook token. The director logs in separately through a one-time link, so an ant's token can never approve its own work.

## Live Office

![Three ants waiting for a prompt, working at their desks, asking a question and walking to the break room](docs/demo/live-office.gif)

<sub>Three ants, a backend penguin, a frontend cat and a test shiba, each on its own task. They clock in waiting for your prompt, work at their desks with the latest tool in their bubble, one asks you a question and gets an orange "!", and one clocks out and walks to the break room. Recorded with replayed hooks, not on real Claude sessions.</sub>

## How It Works

```
Claude Code sessions (your terminals)
   │  hooks: PreToolUse, PostToolUse, Stop, SessionEnd ... (HTTP), SessionStart (curl command)
   ▼
Ilgaemi daemon (127.0.0.1)
   ingest     receive hooks, check the token and the project folder
   session    link a session to its task by header or branch
   task       state machine, ant declarations, director actions
   vault      read and write task Markdown safely
   verify     run build and test commands, grade the result
   report     activity feed, daily summary, direction check
   notify     macOS notifications on question, blocked and review
   character  the character each role gets in the live office
   api        REST and server-sent events for the screen
   │                    │                         │
   ▼                    ▼                         ▼
SQLite (derived)   Vault Markdown (source)   Browser (live updates)
```

- Only sessions started with `ilgaemi start` run Ilgaemi's hooks, and the `X-Ilgaemi-Task` header links each one to its task. A session started with plain `claude` runs none of them and is not recorded.
- The vault is the source of truth. SQLite only holds events and caches that can be rebuilt from it.
- Ilgaemi writes nothing into `~/.claude`. `ilgaemi install-hooks` writes its hooks to `~/.ilgaemi/claude-settings.json`, and `ilgaemi start` hands that file to Claude Code with `claude --settings`. With the gate bundle it also writes the review agent to `~/.ilgaemi/claude-agents.json`, handed over with `claude --agents`, which the stop gate asks the ant to call before finishing. Hooks and the review agent left in `~/.claude` by earlier versions are removed on install, after a backup. Ilgaemi's own data lives in `~/.ilgaemi/`.

## Install (macOS)

One command downloads a bundle with its own Java runtime, puts `ilgaemi` on your `PATH`, starts the daemon at every login and opens the first-run screen. You need only Git and Claude Code.

```bash
curl -fsSL https://github.com/kitoha/Ilgaemi/releases/latest/download/install.sh | bash
```

No release is published yet, so the command above does not work today. Until then, build the bundle yourself and install it from disk (building needs a full JDK 25, Node.js and pnpm).

```bash
scripts/package.sh
ILGAEMI_DOWNLOAD_URL="file://$PWD/build/dist" bash build/dist/install.sh
```

The program lives in `~/.ilgaemi/app` and the command is linked at `~/.local/bin/ilgaemi`. Running the installer again replaces the program with the newer one. If the newer one does not start, the previous one is put back and registered again.

To remove it:

```bash
ilgaemi uninstall
```

This removes Ilgaemi's hook file (and any Ilgaemi hooks an earlier version left in `~/.claude/settings.json`, after a backup), the login start and the program. Your task documents, and the settings and records in `~/.ilgaemi/`, are kept.

## Requirements to run from source

- macOS or Linux
- Java 25
- Node.js 24 and pnpm (to build the web app)
- Git
- Claude Code

## Getting Started

Ilgaemi is in early development. These steps run it from source.

1. Build the daemon. The web app is built into the same jar.

   ```bash
   ./gradlew build
   ```

2. Start the daemon and open the screen.

   ```bash
   java -jar server/build/libs/server.jar
   cli/ilgaemi open
   ```

   To start the daemon at every login on macOS, register it with launchd. The plist records your current `PATH` and `JAVA_HOME` so verification commands find the same tools, so run it from a shell where they work. launchd restarts the daemon if it exits with a non-zero code, which includes being killed with `kill`, so stop it with `cli/ilgaemi uninstall-launchd`. Logs go to `~/.ilgaemi/daemon.log`.

   ```bash
   cli/ilgaemi install-launchd --jar server/build/libs/server.jar
   ```

3. Follow the first-run screen. Pick a project folder, choose where its documents go, confirm the check commands, install the hooks and answer three questions about what you are building. You can change these later under Settings (설정).

   The screen writes `~/.ilgaemi/config.yml` for you. You can also edit it by hand.

   ```yaml
   ilgaemi:
     schema: 1
     port: 7420
     projects:
       - name: my-app
         root: ~/code/my-app
         vault: ~/code/my-app/vault
         verify:
           fast: ["./gradlew", "test", "--offline", "--no-daemon"]
           full: ["./gradlew", "build", "--no-daemon"]
   ```

   `root` must not be a subfolder of the git repository's main checkout. Such a registration is not supported: `ilgaemi start` creates task worktrees under the main checkout, which is outside `root`.

4. Start an ant on a task.

   ```bash
   cli/ilgaemi start T01
   ```

   Run it from any folder. Inside a registered project it starts there; anywhere else it looks for the registered project whose documents hold that task (asking the daemon, or reading `~/.ilgaemi/config.yml` when the daemon is off), and `--project <name>` picks one when several do. `ilgaemi start` without a task ID picks the current project's first todo task whose dependencies are done; this needs the daemon. In that project it prepares a git worktree for the task at `.worktrees/T01` under the main checkout, on the branch `ilgaemi/T01`, and starts Claude there with this `ilgaemi` command on its `PATH`, so the ant's `claim`, `ask`, `wait` and `done` work even when you ran it as `cli/ilgaemi` without installing it. A new branch starts from `origin`'s default branch, or from the main checkout's current commit if that is unknown. An existing worktree or branch for the task is reused. Unless git already ignores it, `/.worktrees/` is added to the repository's `.git/info/exclude`. The command fails if the task branch is checked out outside the main checkout, if `.worktrees` is a link leading outside it, or if its worktree is still being created or was left half made. It also fails if there is a `.git` here or above that git cannot read, and it removes variables such as `GIT_DIR` and `GIT_WORK_TREE` before doing anything. Outside a git repository, Claude starts in the current folder with a warning. Claude gets Ilgaemi's hooks and review agent from `~/.ilgaemi/` through `--settings` and `--agents`. Claude keeps only the last of each, so `ilgaemi start` refuses your own `--settings` or `--agents`. Without installed hooks it starts Claude with a warning that the session is not recorded.

The ant declares its progress from inside the session:

| Command | What it does |
| --- | --- |
| `ilgaemi claim` | Start working on the task |
| `ilgaemi ask "question" --option "A" --option "B"` | Stop and ask the director, with the options the ant considered |
| `ilgaemi wait T02` | Wait until another task is done |
| `ilgaemi done` | Declare the work finished and start the full verification |

### Try it without Claude

`scripts/demo.sh` starts a throwaway daemon in a temporary home, replays recorded hook events from a few fake sessions and opens the browser. Your real `~/.ilgaemi` and `~/.claude` are left alone.

```bash
scripts/demo.sh
```

## Task Documents

A task is one Markdown file. The front matter is the source of truth for its state.

```markdown
---
id: T01
schema: 1
state: 할 일
role: 백엔드
deps: []
---

# Show the greeting

## 문제
- Why this task exists.

## 완료 기준
- [ ] A result you can check.
```

When the work is done, the ant adds a short record: the problem, what it changed, how it checked it, and what is left. If the record is missing, the stop gate asks the ant to write it before clocking out.

## Where This Is Going

Phase 1 was about trust: seeing every session, keeping tasks in plain Markdown, and accepting only verified work. Phase 2 cut the director's work down to picking, answering and judging. Ideas for what comes next, not promises:

- A published release, so the one-line install works and nobody has to build from source
- A small helper app to start ants and open the screen from a notification

Ilgaemi will not run Claude on its own, for example in night shifts. Every session is one you started.

## Development

```bash
./gradlew build             # server build and tests (also builds the web app)
cd web && pnpm test         # web unit tests
cd web && pnpm e2e          # end-to-end tests against the real jar
cd web && pnpm e2e:gif      # the same tests, recorded as GIFs
cd web && pnpm gen:api      # regenerate API types from the server's OpenAPI spec
```

```
ilgaemi/
  server/    Kotlin + Spring Boot daemon (module boundaries checked by Spring Modulith)
  web/       React + TypeScript screen, served by the daemon
  cli/       ilgaemi shell script for ants and the director
  scripts/   demo.sh, package.sh (bundle with a Java runtime), install.sh
  docs/      demo recordings
```

| Area | Choice |
| --- | --- |
| Daemon | Kotlin 2.4, Java 25, Spring Boot 4.2. Web requests run on platform threads, background work on virtual threads |
| Storage | SQLite (WAL) for events and caches, Markdown vault as the source of truth |
| Screen | React 19, TypeScript, Vite, TanStack Query |
| Live updates | Server-sent events |
| Tests | JUnit, Vitest, Playwright |

## Principles

- Markdown is the source of truth and the database is derived. A human edit always wins.
- No AI in the loop for judging state. Status comes from hooks, rules and verification results.
- Runs on a Claude subscription alone. Ilgaemi never calls Claude itself.
- Records are short. Not short for its own sake, but so the point lands at once.

## License

MIT
