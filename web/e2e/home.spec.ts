import { expect, test } from '@playwright/test'
import { join } from 'node:path'
import { showCaption } from './lib/caption.ts'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { paced, recordsVideo } from './lib/pace.ts'
import { replayStep, type ReplayTarget } from './lib/replay.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('home')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)

let daemon: RunningDaemon
let target: ReplayTarget

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
  target = { baseUrl: daemon.baseUrl, token: daemon.token, projectRoot: daemon.projectRoot }
  const installed = await fetch(`${daemon.baseUrl}/api/admin/install-hooks`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${daemon.directorToken}` },
  })
  expect(installed.status).toBe(200)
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

async function caption(page: Parameters<typeof showCaption>[0], text: string, pauseMs: number): Promise<void> {
  if (paced) {
    await showCaption(page, text)
    await page.waitForTimeout(pauseMs)
  }
}

async function send(stepIndex: number): Promise<void> {
  const result = await replayStep(scenario, stepIndex, target)
  expect(result.status).toBe(200)
}

for (const colorScheme of ['light', 'dark'] as const) {
  test(`홈 화면 스크린샷 (${colorScheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme })
    await page.goto(await daemon.openUrl('/'))
    await expect(page.getByText('디렉터가 확인할 업무 3건')).toBeVisible()
    await page.screenshot({ path: join(import.meta.dirname, '..', 'e2e-results', 'screenshots', `home-${colorScheme}.png`) })
  })
}

test('질문·막힘·리뷰 업무가 보이고 개미가 출근하면 새로고침 없이 일하는 개미에 나타난다', async ({ page }) => {
  test.info().annotations.push({ type: 'gif', description: scenario.name })
  await page.goto(await daemon.openUrl('/'))
  await page.evaluate(() => {
    ;(window as unknown as { __notReloaded: boolean }).__notReloaded = true
  })

  const inbox = page.getByRole('region', { name: '오늘 볼 것' })
  await expect(inbox.getByRole('listitem')).toHaveCount(3)
  await expect(inbox).toContainText('Modulith verify')
  await expect(inbox).toContainText('TreeHasher')
  await expect(inbox).toContainText('hooks 수신')
  await expect(inbox.getByRole('link', { name: /T12.*답변/ })).toBeVisible()
  await expect(page.getByRole('region', { name: '프로젝트' })).toContainText('6개 중 0개 완료')
  await expect(page.getByRole('region', { name: '프로젝트' })).toContainText('다음 할 일 · T05 GitHub Actions CI')
  await expect(page.getByText('지금 일하는 개미가 없어요.')).toBeVisible()
  await caption(page, '오늘 볼 업무와 프로젝트 현황이 한눈에 보여요', 2500)

  await send(0)
  const working = page.getByRole('region', { name: '지금 일하는 개미' })
  await expect(working).toContainText('백엔드 개미')
  await expect(working).toContainText('T31')
  await caption(page, '백엔드 개미가 출근하면 바로 나타나요', 2000)

  await send(1)
  await expect(working).toContainText('Bash · pnpm build')
  await expect(page.getByText('개미 2마리가 일하는 중이에요.')).toBeVisible()
  await caption(page, '마지막 도구 활동도 새로고침 없이 바뀌어요', 2000)

  await page.getByRole('dialog', { name: '새 역할 2개가 왔어요' }).getByRole('button', { name: '나중에' }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await working.getByRole('link', { name: '세션 모두 보기' }).click()
  await expect(page).toHaveURL(/\/sessions$/)
  expect(await page.evaluate(() => (window as unknown as { __notReloaded?: boolean }).__notReloaded)).toBe(true)
})
