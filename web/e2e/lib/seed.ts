import { execFileSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { DatabaseSync } from 'node:sqlite'
import type { RunningDaemon } from './daemon.ts'

export function openDatabase(daemon: RunningDaemon): DatabaseSync {
  const database = new DatabaseSync(join(daemon.home, '.ilgaemi', 'ilgaemi.db'))
  database.exec('pragma busy_timeout = 5000')
  return database
}

export function insertEndedSession(database: DatabaseSync, taskId: string, workingDirectory: string): void {
  database
    .prepare(`insert into sessions (id, project_id, task_id, cwd, state, started_at, last_event_at) values (?, 'demo', ?, ?, 'ended', 1000, 2000)`)
    .run(`e2e-session-${taskId}`, taskId, workingDirectory)
}

export function currentTree(directory: string): string {
  const index = join(mkdtempSync(join(tmpdir(), 'ilgaemi-e2e-index-')), 'index')
  const environment = { ...process.env, GIT_INDEX_FILE: index }
  execFileSync('git', ['add', '-A'], { cwd: directory, env: environment, stdio: 'ignore' })
  return execFileSync('git', ['write-tree'], { cwd: directory, env: environment }).toString().trim()
}

export function createVerifiedRepository(daemon: RunningDaemon, taskId: string, repository: string): void {
  mkdirSync(join(repository, 'server', 'ingest'), { recursive: true })
  mkdirSync(join(repository, 'web', 'src'), { recursive: true })
  execFileSync('git', ['init', '--quiet', '--initial-branch', `ilgaemi/${taskId}`], { cwd: repository })
  for (const path of ['server/ingest/Hook.kt', 'server/ingest/Writer.kt', 'web/src/App.tsx']) {
    writeFileSync(join(repository, path), 'done')
  }
  const database = openDatabase(daemon)
  database
    .prepare(
      `insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, exit_code, test_count, grade, started_at, finished_at)
       values (?, 'demo', ?, ?, ?, 'full', 'e2e', 0, 214, 'verified', ?, ?)`,
    )
    .run(`e2e-${taskId}`, taskId, repository, currentTree(repository), Date.now() - 120_000, Date.now() - 60_000)
  insertEndedSession(database, taskId, repository)
  database.close()
}
