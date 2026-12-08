import { expect, test } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { loadScenario } from './lib/scenario.ts'
import { currentTree, insertEndedSession, openDatabase } from './lib/seed.ts'

const scenario = loadScenario('verdict')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)
const screenshotsDirectory = join(import.meta.dirname, '..', 'e2e-results', 'screenshots')

let daemon: RunningDaemon

function createVerifiedRepository(taskId: string): void {
  const repository = join(daemon.projectRoot, `verdict-repo-${taskId}`)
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
       values (?, 'demo', ?, ?, ?, 'full', 'e2e', 0, 214, 'verified', 1000, 2000)`,
    )
    .run(`e2e-${taskId}`, taskId, repository, currentTree(repository))
  insertEndedSession(database, taskId, repository)
  database.close()
}

function documentText(taskId: string): string {
  const vault = join(daemon.projectRoot, 'vault', '업무')
  const name = readdirSync(vault).find((candidate) => candidate.startsWith(`${taskId}-`))
  return readFileSync(join(vault, String(name)), 'utf8')
}

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
  const installed = await fetch(`${daemon.baseUrl}/api/admin/install-hooks`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${daemon.directorToken}` },
  })
  expect(installed.status).toBe(200)
  createVerifiedRepository('T09')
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

test('홈의 판정 대기에서 판정 카드로 들어가 고쳐 오기를 보내면 메모가 업무 문서에 남는다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/'))
  await page.getByRole('link', { name: 'T09 훅 수신 판정하기' }).click()

  await expect(page.getByRole('heading', { level: 1, name: /T09/ })).toBeVisible()
  await expect(page.getByRole('region', { name: '해결' })).toContainText('한 트랜잭션으로 묶어 저장')
  await expect(page.getByRole('region', { name: '바뀐 곳' })).toContainText('server/ingest')
  await expect(page.getByRole('region', { name: '근거 (기계가 확인)' })).toContainText('전체 검사 통과 · 테스트 214개')
  await expect(page.getByRole('region', { name: '남은 일' })).toContainText('실패한 알림 재발송')
  await expect(page.getByRole('button', { name: '승인', exact: true })).toBeEnabled()
  await expect(page.getByText('승인은 판정만 기록해요. 코드 병합은 직접 하세요.')).toBeVisible()
  await page.setViewportSize({ width: 1280, height: 1100 })
  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme })
    await page.screenshot({ path: join(screenshotsDirectory, `verdict-card-${colorScheme}.png`), animations: 'disabled' })
  }

  await page.getByRole('button', { name: '고쳐 오기' }).click()
  const dialog = page.getByRole('dialog', { name: 'T09 고쳐 오기' })
  await dialog.getByRole('textbox', { name: '메모' }).fill('실패 경로 테스트를 더해 주세요')
  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme })
    await page.screenshot({ path: join(screenshotsDirectory, `verdict-rework-${colorScheme}.png`), animations: 'disabled' })
  }
  await dialog.getByRole('button', { name: '고쳐 오기' }).click()

  await expect(page.getByText('고쳐 오라고 돌려보냈어요')).toBeVisible()
  await expect(page.getByRole('link', { name: '다음 판정 T10' })).toBeVisible()
  const saved = documentText('T09')
  expect(saved).toContain('state: 할 일')
  expect(saved).toContain('## 판정')
  expect(saved).toMatch(/- \d{4}-\d{2}-\d{2} 고쳐 오기: 실패 경로 테스트를 더해 주세요/)

  await page.getByRole('link', { name: '다음 판정 T10' }).click()
  await expect(page.getByRole('button', { name: '승인', exact: true })).toBeDisabled()
  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme })
    await page.screenshot({ path: join(screenshotsDirectory, `verdict-blocked-${colorScheme}.png`), animations: 'disabled' })
  }
})
