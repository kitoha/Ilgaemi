import { expect, test } from '@playwright/test'
import { readdirSync, readFileSync } from 'node:fs'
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

function documentPath(taskId: string): string {
  const directory = join(daemon.projectRoot, 'vault', '업무')
  const name = readdirSync(directory).find((candidate) => candidate.startsWith(`${taskId}-`))
  return join(directory, String(name))
}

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

const screenshotsDirectory = join(import.meta.dirname, '..', 'e2e-results', 'screenshots')

test('나에게 온 일이 보이고 개미의 활동이 새로고침 없이 쌓이며 질문에 바로 답한다', async ({ page }) => {
  test.info().annotations.push({ type: 'gif', description: scenario.name })
  await page.goto(await daemon.openUrl('/'))
  await page.evaluate(() => {
    ;(window as unknown as { __notReloaded: boolean }).__notReloaded = true
  })

  const inbox = page.getByRole('region', { name: '나에게 온 일' })
  await expect(inbox.getByRole('listitem')).toHaveCount(3)
  await expect(inbox).toContainText('TreeHasher')
  await expect(inbox.getByRole('link', { name: /T09.*판정하기/ })).toBeVisible()
  await expect(inbox).toContainText('경계 검사를 어떻게 할지 정해 주세요.')
  await expect(page.getByRole('region', { name: '프로젝트' })).toContainText('6개 중 0개 끝')
  await expect(page.getByRole('region', { name: '프로젝트' })).toContainText('다음 할 일 · T05 GitHub Actions CI')
  const activity = page.getByRole('region', { name: '활동' })
  await expect(activity).toContainText('아직 활동이 없어요. 개미가 출근하면 한 줄씩 쌓여요.')
  await expect(page.getByRole('region', { name: '라이브 오피스' }).getByRole('link', { name: '크게 보기' })).toBeVisible()
  await caption(page, '나에게 온 일과 활동, 오피스가 한 화면에 보여요', 2500)

  await send(0)
  await expect(page.getByText('개미 1마리가 일하는 중이에요.')).toBeVisible()
  await page.getByRole('dialog', { name: /새 역할/ }).getByRole('button', { name: '나중에' }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)

  await send(1)
  await expect(activity.getByRole('listitem').first()).toContainText('명령 실행: pnpm build')
  const laterRoles = page.getByRole('dialog', { name: /새 역할/ })
  await laterRoles.getByRole('button', { name: '나중에' }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await caption(page, '개미가 명령을 돌리면 활동에 한 줄이 쌓여요', 2000)

  await send(2)
  await expect(activity.getByRole('listitem').first()).toContainText('src/notes.txt 고침')
  await expect(activity.getByRole('listitem').first()).toContainText('백엔드 개미 · T31')
  await send(3)
  await expect(activity.getByRole('listitem').first()).toContainText('커밋 0bef0a7')
  await expect(activity.getByRole('listitem')).toHaveCount(3)
  await caption(page, '파일 수정과 커밋도 새로고침 없이 쌓여요', 2000)

  await page.setViewportSize({ width: 1280, height: 1300 })
  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme })
    await page.screenshot({ path: join(screenshotsDirectory, `home-${colorScheme}.png`), animations: 'disabled' })
  }
  await page.setViewportSize({ width: 1000, height: 1700 })
  await page.screenshot({ path: join(screenshotsDirectory, 'home-narrow.png'), animations: 'disabled' })
  await page.setViewportSize({ width: 1280, height: 800 })
  await page.emulateMedia({ colorScheme: 'light' })

  await inbox.getByRole('button', { name: '2. ArchUnit으로 직접 만들기' }).click()
  await expect(page.getByText('답했어요. T12는 할 일로 돌아갔어요.')).toBeVisible()
  await expect(inbox.getByRole('listitem')).toHaveCount(2)
  expect(readFileSync(documentPath('T12'), 'utf8')).toContain('ArchUnit으로 직접 만들기')
  expect(await page.evaluate(() => (window as unknown as { __notReloaded?: boolean }).__notReloaded)).toBe(true)
})
