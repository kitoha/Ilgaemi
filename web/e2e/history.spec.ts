import { expect, test } from '@playwright/test'
import { DatabaseSync } from 'node:sqlite'
import { join } from 'node:path'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('history')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)

let daemon: RunningDaemon

const MINUTE = 60_000
const DAY = 24 * 60 * MINUTE

function seedHistory(): void {
  const now = Date.now()
  const database = new DatabaseSync(join(daemon.home, '.ilgaemi', 'ilgaemi.db'))
  database.exec('pragma busy_timeout = 5000')
  const transition = database.prepare(
    `insert into task_transitions (project_id, task_id, from_state, to_state, actor, reason, at) values ('demo', ?, ?, ?, ?, ?, ?)`,
  )
  transition.run('T08', '리뷰 대기', '완료', 'director', '검증한 트리 그대로 승인했어요', now - 2 * MINUTE)
  transition.run('T09', '진행 중', '리뷰 대기', 'session', null, now - 5 * MINUTE)
  transition.run('T30', '진행 중', '막힘', 'session', '임시 인덱스로 write-tree를 하면 서브모듈 경로에서 실패해요', now - 3 * DAY)
  database
    .prepare(
      `insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, exit_code, grade, started_at, finished_at)
       values ('e2e-h1', 'demo', 'T09', '/nowhere', 'tree', 'full', 'e2e', 0, 'verified', ?, ?)`,
    )
    .run(now - 6 * MINUTE, now - 5 * MINUTE - 1000)
  database.close()
}

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
  seedHistory()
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
  test(`업무 기록 스크린샷 (${colorScheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme })
    await page.goto(await daemon.openUrl('/projects/demo/history'))
    await expect(page.getByRole('heading', { name: '업무 기록' })).toBeVisible()
    await expect(page.getByRole('region', { name: /^오늘 · / })).toContainText('2건')
    await page.screenshot({ path: join(import.meta.dirname, '..', 'e2e-results', 'screenshots', `history-${colorScheme}.png`), fullPage: true })
  })
}

test('보드에서 기록으로 전환하고 필터를 고른 뒤 줄을 눌러 상세에 갔다가 뒤로 오면 같은 필터의 기록이다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/projects/demo/board'))
  await page.getByRole('group', { name: '보기 전환' }).getByRole('link', { name: '기록' }).click()
  await expect(page).toHaveURL(/\/projects\/demo\/history$/)

  const today = page.getByRole('region', { name: /^오늘 · / })
  await expect(today).toContainText('디렉터')
  await expect(today).toContainText('검증한 트리 그대로 승인했어요')
  await expect(today).toContainText('검사 통과')
  await expect(page.getByRole('region', { name: /^오늘 · / }).getByRole('listitem')).toHaveCount(2)

  await page.getByRole('group', { name: '기록 거르기' }).getByRole('button', { name: /^승인/ }).click()
  await expect(page).toHaveURL(/filter=approved/)
  await expect(page.getByRole('link', { name: /T09/ })).toHaveCount(0)

  await page.getByRole('link', { name: /T08/ }).click()
  await expect(page).toHaveURL(/\/projects\/demo\/tasks\/T08$/)

  await page.locator('main').getByRole('link', { name: '기록', exact: true }).click()
  await expect(page).toHaveURL(/\/projects\/demo\/history\?filter=approved$/)
  await expect(page.getByRole('group', { name: '기록 거르기' }).getByRole('button', { name: /^승인/ })).toHaveAttribute('aria-pressed', 'true')
})

test('사이드바의 기록 메뉴도 같은 화면이다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/projects/demo/board'))
  await page.getByRole('navigation', { name: '주요 메뉴' }).getByRole('link', { name: '기록' }).click()
  await expect(page.getByRole('heading', { name: '업무 기록' })).toBeVisible()
})
