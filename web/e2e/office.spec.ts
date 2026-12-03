import { expect, test } from '@playwright/test'
import { join } from 'node:path'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('office')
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

test.afterEach(async ({}, testInfo) => {
  if (testInfo.status !== testInfo.expectedStatus) {
    await testInfo.attach('server.log', { path: daemon.logFile })
  }
})

for (const colorScheme of ['light', 'dark'] as const) {
  test(`라이브 오피스 스크린샷 (${colorScheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme })
    await page.goto(await daemon.openUrl('/office'))

    await expect(page.getByText('01 demo')).toBeVisible()
    await expect(page.getByRole('list', { name: '프로젝트' })).toContainText('진행률 33% · 3개 중 1개 완료')
    await expect.poll(() => page.evaluate(() => {
      const canvas = document.querySelector('canvas') as HTMLCanvasElement
      const pixel = canvas.getContext('2d')?.getImageData(5 * 48, 3 * 48, 1, 1).data
      return pixel === undefined ? 0 : pixel[3]
    })).toBe(255)
    await page.screenshot({ path: join(import.meta.dirname, '..', 'e2e-results', 'screenshots', `office-${colorScheme}.png`), fullPage: true })
  })
}

test('사이드바 오피스 메뉴로 들어가고 새로고침해도 같은 화면이다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/'))
  await page.getByRole('navigation', { name: '주요 메뉴' }).getByRole('link', { name: '오피스' }).click()
  await expect(page).toHaveURL(/\/office$/)
  await expect(page.getByRole('heading', { name: '라이브 오피스' })).toBeVisible()

  await page.reload()
  await expect(page.getByRole('heading', { name: '라이브 오피스' })).toBeVisible()
  await expect(page.getByRole('img', { name: /방 네 개/ })).toBeVisible()
})
