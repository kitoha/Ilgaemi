import { expect, test } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { loadScenario } from './lib/scenario.ts'
import { insertEndedSession, openDatabase } from './lib/seed.ts'

const scenario = loadScenario('board-reject')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)

let daemon: RunningDaemon
let repository: string

function currentTree(directory: string): string {
  const index = join(mkdtempSync(join(tmpdir(), 'ilgaemi-e2e-index-')), 'index')
  const environment = { ...process.env, GIT_INDEX_FILE: index }
  execFileSync('git', ['add', '-A'], { cwd: directory, env: environment, stdio: 'ignore' })
  return execFileSync('git', ['write-tree'], { cwd: directory, env: environment }).toString().trim()
}

function seedVerifiedRun(): void {
  const database = openDatabase(daemon)
  database
    .prepare(
      `insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, exit_code, grade, started_at, finished_at)
       values ('e2e-v1', 'demo', 'T14', ?, ?, 'full', 'e2e', 0, 'verified', 1, 2)`,
    )
    .run(repository, currentTree(repository))
  insertEndedSession(database, 'T14', repository)
  database.close()
}

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
  repository = join(daemon.projectRoot, 'review-repo')
  mkdirSync(repository, { recursive: true })
  execFileSync('git', ['init', '--quiet', '--initial-branch', 'ilgaemi/T14'], { cwd: repository })
  writeFileSync(join(repository, 'work.txt'), 'done')
  seedVerifiedRun()
})

test.afterAll(async () => {
  if (daemon !== undefined) {
    await daemon.stop()
  }
})

test.afterEach(async ({}, testInfo) => {
  if (testInfo.status !== testInfo.expectedStatus) {
    await testInfo.attach('server.log', { path: daemon.logFile })
  }
})

test('분류 칩을 고른 반려가 서버에서 받아들여져 업무가 할 일 칸으로 돌아간다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/projects/demo/board'))

  const review = page.getByRole('region', { name: /^리뷰 대기/ })
  await review.getByRole('button', { name: '반려' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: '테스트 부족' }).click()
  await dialog.getByRole('textbox', { name: '반려 사유' }).fill('실패 경로 테스트가 없어요')
  await dialog.getByRole('button', { name: '반려', exact: true }).click()

  await expect(dialog).toHaveCount(0)
  await expect(page.getByRole('alert')).toHaveCount(0)
  await expect(page.getByRole('region', { name: /^할 일/ })).toContainText('Vite·React·TS 뼈대')
  await expect(review).not.toContainText('Vite·React·TS 뼈대')

  const vault = join(daemon.projectRoot, 'vault', '업무')
  const document = readdirSync(vault).find((name) => name.startsWith('T14-'))
  expect(document).toBeDefined()
  expect(readFileSync(join(vault, document as string), 'utf8')).toContain('실패 경로 테스트가 없어요')

  await page.goto(`${daemon.baseUrl}/projects/demo/history`)
  const rejected = page.getByRole('listitem').filter({ hasText: 'T14' })
  await expect(rejected).toContainText('리뷰 대기')
  await expect(rejected).toContainText('할 일')
  await expect(rejected).toContainText('반려')
  await expect(rejected).toContainText('실패 경로 테스트가 없어요')
  await page.screenshot({ path: join(import.meta.dirname, '..', 'e2e-results', 'screenshots', 'history-reject.png'), fullPage: true })
})
