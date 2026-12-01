import { expect, test } from '@playwright/test'
import { join } from 'node:path'
import { showCaption } from './lib/caption.ts'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { paced, recordsVideo } from './lib/pace.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('board')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)

let daemon: RunningDaemon

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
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

for (const colorScheme of ['light', 'dark'] as const) {
  test(`업무 보드 스크린샷 (${colorScheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme })
    await page.goto(await daemon.openUrl('/projects/demo/board'))
    await expect(page.getByText('12개 중 1개 완료')).toBeVisible()
    await page.screenshot({ path: join(import.meta.dirname, '..', 'e2e-results', 'screenshots', `board-${colorScheme}.png`), fullPage: true })
  })
}

test('다른 탭에서 개미가 질문하면 새로고침 없이 카드가 할 일 칸으로 옮겨 간다', async ({ page }) => {
  test.info().annotations.push({ type: 'gif', description: scenario.name })
  await page.goto(await daemon.openUrl('/projects/demo/board'))
  await page.evaluate(() => {
    ;(window as unknown as { __notReloaded: boolean }).__notReloaded = true
  })

  const todo = page.getByRole('region', { name: /^할 일/ })
  const progress = page.getByRole('region', { name: /^진행 중/ })
  await expect(todo).toContainText('세션과 업무 연결')
  await expect(todo.getByRole('link', { name: 'T09' })).toBeVisible()
  await expect(todo).toContainText('완료를 기다려요')
  await expect(page.getByRole('region', { name: /^완료/ })).toContainText('T03')
  await expect(page.getByRole('region', { name: /^리뷰 대기/ }).getByRole('link', { name: '자세히 보기' })).toBeVisible()
  await expect(todo.getByRole('button', { name: /개 더 보기/ })).toBeVisible()
  await expect(progress).toContainText('ProcessRunner')
  await caption(page, '업무 상태 7개가 칸 4개로 묶여 보여요', 2500)

  const response = await fetch(`${daemon.baseUrl}/api/ant/tasks/T31/ask?project=demo&reason=${encodeURIComponent('버전을 정해 주세요.')}`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${daemon.token}` },
  })
  expect(response.status).toBe(200)

  await expect(progress).not.toContainText('ProcessRunner')
  await todo.getByRole('button', { name: /개 더 보기/ }).click()
  await expect(todo).toContainText('ProcessRunner')
  await expect(todo).toContainText('버전을 정해 주세요.')
  await caption(page, '개미가 질문하면 카드가 바로 옮겨 가요', 2500)
  expect(await page.evaluate(() => (window as unknown as { __notReloaded?: boolean }).__notReloaded)).toBe(true)
})
