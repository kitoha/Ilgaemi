import { execFileSync } from 'node:child_process'
import { mkdtempSync } from 'node:fs'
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
