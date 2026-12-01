import { expect, test } from '@playwright/test'
import { join } from 'node:path'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('states')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)
const screenshotPath = (name: string) => join(import.meta.dirname, '..', 'e2e-results', 'screenshots', `${name}.png`)

let daemon: RunningDaemon

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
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

test('index.html은 매번 다시 확인하고 해시가 붙은 파일은 오래 캐시한다', async ({ request }) => {
  const index = await request.get(`${daemon.baseUrl}/`)
  expect(index.headers()['cache-control']).toContain('no-cache')

  const asset = /\/assets\/[^"']+\.js/.exec(await index.text())?.[0]
  expect(asset).toBeDefined()
  const cached = await request.get(`${daemon.baseUrl}${asset}`)
  expect(cached.headers()['cache-control']).toContain('immutable')
})

for (const colorScheme of ['light', 'dark'] as const) {
  test(`문서 오류와 훅 꺼짐 경고 스크린샷 (${colorScheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme })
    await page.goto(await daemon.openUrl('/projects/demo/board'))

    await expect(page.getByRole('region', { name: '알림' })).toContainText('Claude Code 훅이 꺼져 있어요')
    await expect(page.getByRole('region', { name: /^문서 오류/ })).toContainText('같은 ID가 두 문서에 있어요')
    await page.screenshot({ path: screenshotPath(`states-board-${colorScheme}`), fullPage: true })
  })

  test(`인증 필요 화면 스크린샷 (${colorScheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme })
    await page.goto(`${daemon.baseUrl}/auth-required`)

    await expect(page.getByRole('heading', { name: '다시 열어 주세요' })).toBeVisible()
    await page.screenshot({ path: screenshotPath(`auth-required-${colorScheme}`), fullPage: true })
  })
}

test('문서 오류 카드에 두 문서 경로가 보이고 없는 state 값은 고칠 방법과 함께 보인다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/projects/demo/board'))

  const problems = page.getByRole('region', { name: /^문서 오류/ })
  await expect(problems).toContainText('없는 state 값이에요: "완료됨"')
  await expect(problems).toContainText('중 하나로 고쳐 주세요')
  await expect(problems.getByRole('button', { name: '두 문서 경로 복사' })).toBeVisible()
  await expect(problems.getByRole('button', { name: '문서 경로 복사', exact: true })).toBeVisible()
})

test('훅 다시 설치 버튼을 누르면 경고 띠가 새로고침 없이 사라진다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/projects/demo/board'))

  const banners = page.getByRole('region', { name: '알림' })
  await expect(banners).toContainText('Claude Code 훅이 꺼져 있어요')
  await banners.getByRole('button', { name: '다시 설치' }).click()

  await expect(banners).not.toContainText('Claude Code 훅이 꺼져 있어요')
})
