import { expect, test, type Page } from '@playwright/test'
import { join } from 'node:path'
import { showCaption } from './lib/caption.ts'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { paced, recordsVideo } from './lib/pace.ts'
import { replayStep, type ReplayTarget } from './lib/replay.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('office-sessions')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)

let daemon: RunningDaemon
let target: ReplayTarget

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
  target = { baseUrl: daemon.baseUrl, token: daemon.token, projectRoot: daemon.projectRoot }
  const saved = await fetch(`${daemon.baseUrl}/api/role-characters`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json', Cookie: await daemon.directorCookie(), Origin: daemon.baseUrl },
    body: JSON.stringify({
      decisions: [
        { projectId: scenario.project.name, role: '백엔드', character: 'shiba' },
        { projectId: scenario.project.name, role: '프런트', character: 'penguin' },
      ],
    }),
  })
  expect(saved.status).toBe(200)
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
  if (paced) {
    await page.waitForTimeout(step?.pauseMs ?? 0)
  }
}

async function bubbleCenterY(page: Page, text: string): Promise<number> {
  const box = await page.getByRole('list', { name: '개미 상태' }).getByRole('listitem').filter({ hasText: text }).boundingBox()
  expect(box).not.toBeNull()
  return (box?.y ?? 0) + (box?.height ?? 0) / 2
}

test('세션이 새로고침 없이 책상에 나타나 말풍선을 띄우고, 퇴근하면 걸어서 휴게실로 간다', async ({ page }) => {
  test.info().annotations.push({ type: 'gif', description: scenario.name })
  await page.goto(await daemon.openUrl('/office'))
  await page.evaluate(() => {
    ;(window as unknown as { __notReloaded: boolean }).__notReloaded = true
  })
  const bubbles = page.getByRole('list', { name: '개미 상태' })
  await expect(page.getByText('연결됨')).toBeVisible()
  await expect(bubbles.getByRole('listitem')).toHaveCount(0)

  await send(page, 0)
  await expect(bubbles.getByRole('listitem')).toHaveCount(1)
  await expect(page.getByText('1마리 일하는 중')).toBeVisible()

  await send(page, 1)
  await expect(bubbles.getByRole('listitem')).toHaveCount(2)

  await send(page, 2)
  await expect(bubbles).toContainText('Bash · ./gradlew test --offline')
  await send(page, 3)

  const frontend = bubbles.getByRole('listitem').filter({ hasText: '프런트 개미' })
  await expect(frontend).toContainText('디렉터를 기다려요')
  await expect(frontend.getByRole('img', { name: '디렉터를 기다려요' })).toBeVisible()
  await expect(frontend.getByRole('img', { name: '디렉터 기다림' })).toBeVisible()
  const backend = bubbles.getByRole('listitem').filter({ hasText: '백엔드 개미' })
  await expect(backend.getByRole('img', { name: '디렉터를 기다려요' })).toHaveCount(0)
  await expect(backend.getByRole('img', { name: '일하는 중' })).toBeVisible()

  await expect.poll(() => page.evaluate(() => document.querySelectorAll('[data-working="true"]').length)).toBe(2)
  const stage = await page.locator('canvas').boundingBox()
  const topHalfEnd = (stage?.y ?? 0) + (stage?.height ?? 0) / 2
  await expect.poll(() => bubbleCenterY(page, '백엔드 개미')).toBeLessThan(topHalfEnd)

  await send(page, 4)
  await expect(page.locator('[data-working="false"]')).toContainText('퇴근했어요')
  await expect.poll(() => bubbleCenterY(page, '퇴근했어요'), { timeout: 20_000 }).toBeGreaterThan(topHalfEnd)
  await expect(bubbles.getByRole('listitem')).toHaveCount(2)

  expect(await page.evaluate(() => (window as unknown as { __notReloaded?: boolean }).__notReloaded)).toBe(true)
  await expect(page.getByRole('dialog')).toHaveCount(0)
  const roleStrip = page.getByRole('list', { name: '역할 캐릭터' })
  await expect(roleStrip.getByRole('button', { name: /백엔드 개미.*시바/ })).toBeVisible()
  await expect(roleStrip.getByRole('button', { name: /프런트 개미.*펭귄/ })).toBeVisible()
})

test('일시정지하면 그 프로젝트의 개미가 움직이지 않는다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/office'))
  const bubbles = page.getByRole('list', { name: '개미 상태' })
  await expect(bubbles.getByRole('listitem')).toHaveCount(2)
  const pauseButton = page.getByRole('button', { name: '일시정지' })
  await expect(pauseButton).toBeVisible()
  await expect.poll(() => bubbleCenterY(page, '프런트 개미'), { timeout: 20_000 }).toBeGreaterThan(0)
  await pauseButton.click()
  await expect(page.getByRole('button', { name: '다시 움직이기' })).toHaveAttribute('aria-pressed', 'true')
  const before = await bubbleCenterY(page, '프런트 개미')
  await page.waitForTimeout(800)
  expect(await bubbleCenterY(page, '프런트 개미')).toBe(before)
})

for (const colorScheme of ['light', 'dark'] as const) {
  test(`세션이 있는 오피스 스크린샷 (${colorScheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme })
    await page.goto(await daemon.openUrl('/office'))
    await expect(page.getByRole('list', { name: '개미 상태' }).getByRole('listitem')).toHaveCount(2)
    await page.waitForTimeout(6000)
    await page.screenshot({ path: join(import.meta.dirname, '..', 'e2e-results', 'screenshots', `office-sessions-${colorScheme}.png`), fullPage: true })
  })
}
