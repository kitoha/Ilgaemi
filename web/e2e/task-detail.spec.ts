import { expect, test } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { DatabaseSync } from 'node:sqlite'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { documentsDir, loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('task-detail')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)
const screenshotsDirectory = join(import.meta.dirname, '..', 'e2e-results', 'screenshots')

let daemon: RunningDaemon
let repository: string

function currentTree(directory: string): string {
  const index = join(mkdtempSync(join(tmpdir(), 'ilgaemi-e2e-index-')), 'index')
  const environment = { ...process.env, GIT_INDEX_FILE: index }
  execFileSync('git', ['add', '-A'], { cwd: directory, env: environment, stdio: 'ignore' })
  return execFileSync('git', ['write-tree'], { cwd: directory, env: environment }).toString().trim()
}

function seedVerifiedRun(): void {
  const database = new DatabaseSync(join(daemon.home, '.ilgaemi', 'ilgaemi.db'))
  database.exec('pragma busy_timeout = 5000')
  database
    .prepare(
      `insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, exit_code, test_count, grade, started_at, finished_at)
       values ('e2e-v1', 'demo', 'T09', ?, ?, 'full', 'e2e', 0, 18, 'verified', 1000, 2000)`,
    )
    .run(repository, currentTree(repository))
  database
    .prepare(
      `insert into sessions (id, project_id, task_id, cwd, state, started_at, last_event_at) values ('e2e-session-T09', 'demo', 'T09', ?, 'ended', 1000, 2000)`,
    )
    .run(repository)
  database.close()
}

function documentPath(id: string): string {
  const vault = join(daemon.projectRoot, 'vault', '업무')
  const name = readdirSync(vault).find((candidate) => candidate.startsWith(`${id}-`))
  if (name === undefined) {
    throw new Error(`${id} 문서를 찾지 못했어요`)
  }
  return join(vault, name)
}

function writeDocument(id: string, frontmatter: string[], documentFile: string): void {
  const body = readFileSync(join(documentsDir, documentFile), 'utf8')
  writeFileSync(documentPath(id), ['---', ...frontmatter, '---', '', body].join('\n'))
}

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
  repository = join(daemon.projectRoot, 'review-repo')
  mkdirSync(repository, { recursive: true })
  execFileSync('git', ['init', '--quiet', '--initial-branch', 'ilgaemi/T09'], { cwd: repository })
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

for (const colorScheme of ['light', 'dark'] as const) {
  test(`업무 상세 스크린샷 (${colorScheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme })

    await page.goto(await daemon.openUrl('/projects/demo/tasks/T09'))
    await expect(page.getByText(/검증한 트리와 지금 트리가 같아요/)).toBeVisible()
    await page.screenshot({ path: join(screenshotsDirectory, `task-detail-review-${colorScheme}.png`), fullPage: true })

    await page.goto(await daemon.openUrl('/projects/demo/tasks/T12'))
    await expect(page.getByRole('textbox', { name: '답변' })).toBeVisible()
    await page.getByRole('radio', { name: /ArchUnit/ }).check()
    await page.screenshot({ path: join(screenshotsDirectory, `task-detail-question-${colorScheme}.png`), fullPage: true })
  })
}

test('질문에 답하면 문서의 답변에 남고 업무가 할 일로 돌아간다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/projects/demo/tasks/T12'))

  await page.getByRole('radio', { name: /ArchUnit/ }).check()
  await page.getByRole('textbox', { name: '답변' }).pressSequentially('규칙은 직접 관리해요')
  await page.getByRole('button', { name: '답변 보내기' }).click()

  await expect(page.getByText('할 일', { exact: true }).first()).toBeVisible()
  await expect(page.getByRole('textbox', { name: '답변' })).toHaveCount(0)
  const saved = readFileSync(documentPath('T12'), 'utf8')
  expect(saved).toContain('## 답변')
  expect(saved).toContain('2번으로 가요. 규칙은 직접 관리해요')
})

test('상태가 그대로인 문서 본문 편집도 새로고침 없이 화면에 나타난다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/projects/demo/tasks/T05'))
  await expect(page.getByRole('heading', { level: 1, name: /T05/ })).toBeVisible()
  await page.evaluate(() => {
    ;(window as unknown as { __notReloaded: boolean }).__notReloaded = true
  })

  writeDocument('T05', ['id: T05', 'schema: 1', 'state: 할 일', 'role: 인프라', 'deps: []'], 'ci-edited.md')

  await expect(page.getByText('병합 전에 돌릴 검사가 없다.')).toBeVisible()
  expect(await page.evaluate(() => (window as unknown as { __notReloaded?: boolean }).__notReloaded)).toBe(true)
})

test('검증됨이고 트리가 같은 업무를 상세에서 승인하면 완료가 된다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/projects/demo/tasks/T09'))

  await page.getByRole('button', { name: '승인' }).click()

  await expect(page.getByRole('button', { name: '승인' })).toHaveCount(0)
  await expect(page.getByText('완료', { exact: true }).first()).toBeVisible()
  expect(readFileSync(documentPath('T09'), 'utf8')).toContain('state: 완료')
})
