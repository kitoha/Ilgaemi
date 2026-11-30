import { expect, test } from '@playwright/test'
import { join } from 'node:path'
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

test.afterEach(async ({}, testInfo) => {
  if (testInfo.status !== testInfo.expectedStatus) {
    await testInfo.attach('server.log', { path: daemon.logFile })
  }
})

async function send(stepIndex: number): Promise<void> {
  const result = await replayStep(scenario, stepIndex, target)
  expect(result.status, scenario.steps[stepIndex]?.label).toBe(200)
}

async function sessionCount(): Promise<number> {
  const response = await fetch(`${daemon.baseUrl}/api/sessions`)
  return ((await response.json()) as { sessions: unknown[] }).sessions.length
}

test('두 세션이 새로고침 없이 나타나고 퇴근하면 오늘 끝남으로 옮겨 간다', async ({ page }) => {
  await page.goto(`${daemon.baseUrl}/sessions`)
  await page.evaluate(() => {
    ;(window as unknown as { __notReloaded: boolean }).__notReloaded = true
  })
  await expect(page.getByText('연결된 세션이 없어요')).toBeVisible()
  await expect(page.getByText('연결됨')).toBeVisible()

  await send(0)
  const working = page.getByRole('region', { name: '일하는 중' })
  await expect(working.getByRole('listitem')).toHaveCount(1)
  await expect(working).toContainText('백엔드 개미')
  await expect(working).toContainText('T31')
  await expect(working).toContainText('ilgaemi/T31')

  await send(1)
  await expect(working.getByRole('listitem')).toHaveCount(2)
  await expect(working).toContainText('프런트 개미')
  await expect(page.getByRole('link', { name: /^세션\s*2$/ })).toBeVisible()

  await send(2)
  await expect(working.getByRole('listitem').filter({ hasText: '백엔드 개미' })).toContainText('Bash · ./gradlew test --offline')
  await send(3)
  await expect(working.getByRole('listitem').filter({ hasText: '프런트 개미' })).toContainText('Bash · pnpm build')

  await send(4)
  const ended = page.getByRole('region', { name: '오늘 끝남' })
  await expect(ended.getByRole('listitem')).toHaveCount(1)
  await expect(ended).toContainText('백엔드 개미')
  await expect(working.getByRole('listitem')).toHaveCount(1)
  await expect(working).toContainText('프런트 개미')
  await expect(page.getByText('일하는 중 1 · 확인이 필요한 세션 0 · 오늘 끝남 1')).toBeVisible()

  expect(await page.evaluate(() => (window as unknown as { __notReloaded?: boolean }).__notReloaded)).toBe(true)
})

test('토큰이 틀린 훅은 화면에 아무것도 남기지 않는다', async ({ page }) => {
  await page.goto(`${daemon.baseUrl}/sessions`)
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
