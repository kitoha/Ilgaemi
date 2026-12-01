import { expect, test } from '@playwright/test'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { showCaption } from './lib/caption.ts'
import { configText, projectEntry, startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { paced, recordsVideo } from './lib/pace.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('first-run')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)

let daemon: RunningDaemon

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory, registerProject: false })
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
  test(`첫 실행 화면 스크린샷 (${colorScheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme })
    await page.goto(await daemon.openUrl('/setup'))
    await expect(page.getByRole('heading', { name: '일개미를 시작해요' })).toBeVisible()
    await expect(page.getByText('연결됨')).toBeVisible()
    await page.screenshot({ path: join(import.meta.dirname, '..', 'e2e-results', 'screenshots', `first-run-${colorScheme}.png`) })
  })
}

test('설정이 바뀔 때마다 새로고침 없이 다음 단계로 넘어가고 끝나면 오늘 볼 것이 열린다', async ({ page }) => {
  test.info().annotations.push({ type: 'gif', description: scenario.name })
  await page.goto(await daemon.openUrl('/'))
  await page.evaluate(() => {
    ;(window as unknown as { __notReloaded: boolean }).__notReloaded = true
  })

  await expect(page).toHaveURL(/\/setup$/)
  await expect(page.getByRole('heading', { name: '일개미를 시작해요' })).toBeVisible()
  await expect(page.getByText('연결됨')).toBeVisible()
  const steps = page.getByRole('listitem').filter({ has: page.getByRole('heading', { level: 2 }) })
  await expect(steps).toHaveCount(3)
  await expect(steps.nth(1)).toContainText('지금 할 일')
  await expect(steps.nth(1)).toContainText('config.yml')
  await caption(page, '프로젝트가 없어서 첫 실행 화면이 열려요', 2500)

  const projectLines = projectEntry(scenario, daemon.projectRoot)
  writeFileSync(join(daemon.home, '.ilgaemi', 'config.yml'), configText(Number(new URL(daemon.baseUrl).port), projectLines))
  await caption(page, '설정 파일에 프로젝트를 적고 저장해요', 500)
  await expect(steps.nth(2)).toContainText('지금 할 일')
  await expect(steps.nth(1)).toContainText('완료')
  await caption(page, '새로고침 없이 훅 설치 단계로 넘어가요', 2500)

  const response = await fetch(`${daemon.baseUrl}/api/admin/install-hooks`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${daemon.directorToken}` },
  })
  expect(response.status).toBe(200)

  await expect(page).toHaveURL(/\/$/)
  await expect(page.getByRole('heading', { name: '오늘 볼 것', level: 1 })).toBeVisible()
  await caption(page, '훅까지 설치하면 오늘 볼 것이 열려요', 2000)
  expect(await page.evaluate(() => (window as unknown as { __notReloaded?: boolean }).__notReloaded)).toBe(true)
})
