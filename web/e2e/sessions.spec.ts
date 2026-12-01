import { expect, test, type Page } from '@playwright/test'
import { join } from 'node:path'
import { showCaption } from './lib/caption.ts'
import { paced, recordsVideo } from './lib/pace.ts'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { buildHookBody, replayStep, sendHook, type ReplayTarget } from './lib/replay.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('two-sessions')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)

let daemon: RunningDaemon
let target: ReplayTarget

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
  target = { baseUrl: daemon.baseUrl, token: daemon.token, projectRoot: daemon.projectRoot }
})

test.afterAll(async () => {
  if (daemon !== undefined) {
    await daemon.stop()
  }
})

test.afterEach(async ({ page }, testInfo) => {
  const gifName = testInfo.annotations.find((annotation) => annotation.type === 'gif')?.description
  if (recordsVideo && gifName !== undefined) {
    const video = page.video()
    await page.close()
    await video?.saveAs(join(import.meta.dirname, '..', 'e2e-results', 'videos', `${gifName}.webm`))
  }
  if (testInfo.status !== testInfo.expectedStatus) {
    await testInfo.attach('server.log', { path: daemon.logFile })
  }
})

async function send(page: Page, stepIndex: number): Promise<void> {
  const step = scenario.steps[stepIndex]
  if (paced && step !== undefined) {
    await showCaption(page, step.label)
  }
  const result = await replayStep(scenario, stepIndex, target)
  expect(result.status, step?.label).toBe(200)
}

async function settle(page: Page, stepIndex: number): Promise<void> {
  if (paced) {
    await page.waitForTimeout(scenario.steps[stepIndex]?.pauseMs ?? 0)
  }
}

async function sessionCount(): Promise<number> {
  const response = await fetch(`${daemon.baseUrl}/api/sessions`, { headers: { Cookie: await daemon.directorCookie() } })
  return ((await response.json()) as { sessions: unknown[] }).sessions.length
}

test('두 세션이 새로고침 없이 나타나고 퇴근하면 오늘 끝남으로 옮겨 간다', async ({ page }) => {
  test.info().annotations.push({ type: 'gif', description: scenario.name })
  await page.goto(await daemon.openUrl('/sessions'))
  await page.evaluate(() => {
    ;(window as unknown as { __notReloaded: boolean }).__notReloaded = true
  })
  await expect(page.getByText('연결된 세션이 없어요')).toBeVisible()
  await expect(page.getByText('연결됨')).toBeVisible()

  await page.waitForTimeout(paced ? 1500 : 0)
  await send(page, 0)
  const working = page.getByRole('region', { name: '일하는 중' })
  await expect(working.getByRole('listitem')).toHaveCount(1)
  await expect(working).toContainText('백엔드 개미')
  await expect(working).toContainText('T31')
  await expect(working).toContainText('ilgaemi/T31')
  await settle(page, 0)

  await send(page, 1)
  await expect(working.getByRole('listitem')).toHaveCount(2)
  await expect(working).toContainText('프런트 개미')
  await expect(page.getByRole('link', { name: /^세션\s*2$/ })).toBeVisible()
  await settle(page, 1)

  await send(page, 2)
  await expect(working.getByRole('listitem').filter({ hasText: '백엔드 개미' })).toContainText('Bash · ./gradlew test --offline')
  await settle(page, 2)
  await send(page, 3)
  await expect(working.getByRole('listitem').filter({ hasText: '프런트 개미' })).toContainText('Bash · pnpm build')
  await settle(page, 3)

  await send(page, 4)
  const ended = page.getByRole('region', { name: '오늘 끝남' })
  await expect(ended.getByRole('listitem')).toHaveCount(1)
  await expect(ended).toContainText('백엔드 개미')
  await expect(working.getByRole('listitem')).toHaveCount(1)
  await expect(working).toContainText('프런트 개미')
  await expect(page.getByText('일하는 중 1 · 확인이 필요한 세션 0 · 오늘 끝남 1')).toBeVisible()
  await settle(page, 4)

  expect(await page.evaluate(() => (window as unknown as { __notReloaded?: boolean }).__notReloaded)).toBe(true)
})

test('토큰이 틀린 훅은 화면에 아무것도 남기지 않는다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/sessions'))
  const before = await sessionCount()
  await expect(page.getByText('연결됨')).toBeVisible()
  const rows = page.getByRole('listitem')
  const shown = await rows.count()

  const { event, body, task } = buildHookBody(scenario, { label: '가짜', session: 'frontend', fixture: 'session-start', pauseMs: 0 }, 99, daemon.projectRoot)
  const forged = JSON.parse(body) as Record<string, unknown>
  forged.session_id = '99999999-ffff-4fff-8fff-000000000009'
  const result = await sendHook(target, event, JSON.stringify(forged), { token: 'wrong-token', task })

  expect(result.status).toBe(200)
  expect(result.body).toBe('{}')
  await page.waitForTimeout(1500)
  expect(await sessionCount()).toBe(before)
  await expect(rows).toHaveCount(shown)
  await expect(page.getByText('99999999')).toHaveCount(0)
})

test('일회용 URL 없이 열면 인증이 필요하다고 안내한다', async ({ page }) => {
  await page.goto(`${daemon.baseUrl}/sessions`)

  await expect(page).toHaveURL(/\/auth-required$/)
  await expect(page.getByRole('heading', { name: '다시 열어 주세요' })).toBeVisible()
})

test('이미 쓴 일회용 URL로는 다시 들어갈 수 없다', async ({ browser }) => {
  const url = await daemon.openUrl('/sessions')
  const first = await browser.newPage()
  await first.goto(url)
  await expect(first).toHaveURL(/\/sessions$/)
  await first.close()

  const second = await browser.newPage()
  await second.goto(url)
  await expect(second).toHaveURL(/\/auth-required$/)
  await second.close()
})
