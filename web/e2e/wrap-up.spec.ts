import { expect, test } from '@playwright/test'
import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { join } from 'node:path'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('wrap-up')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)
const screenshotsDirectory = join(import.meta.dirname, '..', 'e2e-results', 'screenshots')

let daemon: RunningDaemon

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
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

test('오늘 정리는 일지를 바로 보여 주고 방향 점검은 만든 업무와 출근 버튼으로 이어진다', async ({ page }) => {
  await page.context().grantPermissions(['clipboard-read', 'clipboard-write'])
  await page.goto(await daemon.openUrl('/'))
  const vault = join(daemon.projectRoot, 'vault')
  await expect(page.getByRole('button', { name: '오늘 정리' })).toBeVisible()
  expect(existsSync(join(vault, '일지'))).toBe(false)

  await page.getByRole('button', { name: '오늘 정리' }).click()
  const summary = page.getByRole('dialog', { name: '오늘 정리' })
  await expect(summary).toContainText('일지를 만들었어요.')
  await expect(summary.getByRole('heading', { name: '판정 대기' })).toBeVisible()
  await expect(summary).toContainText('T09')
  const [journal] = readdirSync(join(vault, '일지'))
  await expect(summary).toContainText(`일지/${journal}`)
  expect(readFileSync(join(vault, '일지', String(journal)), 'utf8')).toContain('T09')
  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme })
    await page.screenshot({ path: join(screenshotsDirectory, `wrap-up-daily-${colorScheme}.png`), animations: 'disabled' })
  }
  await page.emulateMedia({ colorScheme: 'light' })
  await summary.getByRole('button', { name: '닫기' }).click()

  await page.getByRole('button', { name: '방향 점검' }).click()
  const check = page.getByRole('dialog', { name: '방향 점검' })
  await expect(check).toContainText('방향 점검 업무를 만들었어요.')
  const link = check.getByRole('link', { name: /방향 점검 \d{4}-\d{2}-\d{2}/ })
  const taskId = (await link.innerText()).split(' ')[0] as string
  await check.getByRole('button', { name: '출근시키기' }).click()
  await expect(check).toContainText('명령을 복사했어요.')
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(`ilgaemi start ${taskId} --project demo`)
  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme })
    await page.screenshot({ path: join(screenshotsDirectory, `wrap-up-direction-${colorScheme}.png`), animations: 'disabled' })
  }
  await check.getByRole('button', { name: '닫기' }).click()

  await page.getByRole('button', { name: '방향 점검' }).click()
  await expect(page.getByRole('dialog', { name: '방향 점검' })).toContainText(`오늘 방향 점검은 ${taskId}`)
  await page.getByRole('dialog').getByRole('link', { name: new RegExp(taskId) }).click()
  await expect(page).toHaveURL(new RegExp(`/projects/demo/tasks/${taskId}$`))
})
