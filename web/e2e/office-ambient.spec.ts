import { expect, test, type Page } from '@playwright/test'
import { join } from 'node:path'
import { showCaption } from './lib/caption.ts'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { paced, recordsVideo } from './lib/pace.ts'
import { replayStep, type ReplayTarget } from './lib/replay.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('office-ambient')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)
const IDLE_SKEW_MILLIS = 200_000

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

async function canvasFingerprint(page: Page): Promise<string> {
  return page.evaluate(() => (document.querySelector('canvas') as HTMLCanvasElement).toDataURL())
}

async function distinctFingerprints(page: Page, samples: number, intervalMillis: number): Promise<number> {
  const seen = new Set<string>()
  for (let index = 0; index < samples; index += 1) {
    seen.add(await canvasFingerprint(page))
    await page.waitForTimeout(intervalMillis)
  }
  return seen.size
}

async function bubbleBox(page: Page, text: string) {
  const box = await page.getByRole('list', { name: '개미 상태' }).getByRole('listitem').filter({ hasText: text }).boundingBox()
  expect(box).not.toBeNull()
  return { x: Math.round(box?.x ?? 0), y: Math.round(box?.y ?? 0) }
}

test('문서에 기록하면 말풍선에 기록 중이 뜨고, 가만히 있어도 숨쉬며, 오래 쉬면 일어나 걷는다', async ({ page }) => {
  test.info().annotations.push({ type: 'gif', description: scenario.name })
  await page.goto(await daemon.openUrl('/office'))
  const bubbles = page.getByRole('list', { name: '개미 상태' })
  await expect(page.getByText('연결됨')).toBeVisible()

  await send(page, 0)
  await send(page, 1)
  await expect(bubbles.getByRole('listitem')).toHaveCount(2)
  await send(page, 2)
  const backend = bubbles.getByRole('listitem').filter({ hasText: '백엔드 개미' })
  await expect(backend).toContainText('기록 중 · T31-process-runner.md')
  await expect(backend.getByRole('img', { name: '문서에 기록 중' })).toBeVisible()
  await send(page, 3)
  const frontend = bubbles.getByRole('listitem').filter({ hasText: '프런트 개미' })
  await expect(frontend).toContainText('Bash · pnpm build')
  await expect(frontend.getByRole('img', { name: '문서에 기록 중' })).toHaveCount(0)

  await expect
    .poll(async () => {
      const first = await backend.boundingBox()
      const second = await frontend.boundingBox()
      if (first === null || second === null) {
        return false
      }
      const apartHorizontally = first.x + first.width <= second.x || second.x + second.width <= first.x
      const apartVertically = first.y + first.height <= second.y || second.y + second.height <= first.y
      return apartHorizontally || apartVertically
    })
    .toBe(true)
  await expect(backend.getByRole('img', { name: '문서에 기록 중' })).toBeVisible()
  const stageBox = await page.locator('canvas').boundingBox()
  for (const bubble of [backend, frontend]) {
    const box = await bubble.boundingBox()
    expect(box?.y ?? -1).toBeGreaterThanOrEqual(stageBox?.y ?? 0)
  }

  await expect.poll(() => bubbleBox(page, '프런트 개미').then((box) => box.y), { timeout: 20_000 }).toBeGreaterThan(0)
  expect(await distinctFingerprints(page, 8, 600)).toBeGreaterThan(1)

  const before = await bubbleBox(page, '프런트 개미')
  await page.evaluate((skew) => {
    const original = Date.now.bind(Date)
    Date.now = () => original() + skew
  }, IDLE_SKEW_MILLIS)
  await expect.poll(() => bubbleBox(page, '프런트 개미'), { timeout: 20_000 }).not.toEqual(before)
  if (paced) {
    await page.waitForTimeout(6000)
  }
})

test('움직임 줄이기에서는 숨쉬기와 어슬렁이 멈춘다', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.addInitScript((skew) => {
    const original = Date.now.bind(Date)
    Date.now = () => original() + skew
  }, IDLE_SKEW_MILLIS)
  await page.goto(await daemon.openUrl('/office'))
  const bubbles = page.getByRole('list', { name: '개미 상태' })
  await expect(bubbles.getByRole('listitem')).toHaveCount(2)
  await expect(bubbles).toContainText('기록 중 · T31-process-runner.md')

  const before = await bubbleBox(page, '프런트 개미')
  expect(await distinctFingerprints(page, 8, 600)).toBe(1)
  expect(await bubbleBox(page, '프런트 개미')).toEqual(before)
})

test('좁은 화면에서 말풍선이 쌓여도 무대 밖으로 잘리지 않고 서로 겹치지 않는다', async ({ page }) => {
  await page.setViewportSize({ width: 900, height: 800 })
  await page.goto(await daemon.openUrl('/office'))
  const bubbles = page.getByRole('list', { name: '개미 상태' }).getByRole('listitem')
  await expect(bubbles).toHaveCount(2)
  const stageBox = await page.locator('canvas').boundingBox()
  await expect
    .poll(async () => {
      const first = await bubbles.nth(0).boundingBox()
      const second = await bubbles.nth(1).boundingBox()
      if (first === null || second === null || stageBox === null) {
        return false
      }
      const inside = first.y >= stageBox.y && second.y >= stageBox.y
      const apart = first.y + first.height <= second.y || second.y + second.height <= first.y
      return inside && apart
    })
    .toBe(true)
})
