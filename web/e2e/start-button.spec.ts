import { expect, test } from '@playwright/test'
import { join } from 'node:path'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { replayStep } from './lib/replay.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('start-button')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)

let daemon: RunningDaemon

test.use({ permissions: ['clipboard-read', 'clipboard-write'] })

test.beforeEach(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
})

test.afterEach(async ({}, testInfo) => {
  if (testInfo.status !== testInfo.expectedStatus) {
    await testInfo.attach('server.log', { path: daemon.logFile })
  }
  await daemon.stop()
})

test('화면에서 만든 업무의 출근 명령을 복사하고 세션이 연결되면 출근했어요로 바뀐다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/projects/demo/board'))
  await page.evaluate(() => {
    ;(window as unknown as { __notReloaded: boolean }).__notReloaded = true
  })
  await expect(page.getByText('연결됨')).toBeVisible()

  await page.getByRole('button', { name: '+ 새 업무' }).click()
  const dialog = page.getByRole('dialog', { name: '새 업무' })
  await dialog.getByRole('textbox', { name: '무엇을 할까요?' }).fill('결제 응답이 느린 것 고치기')
  await dialog.getByText('더 적기 (선택)').click()
  await dialog.getByRole('combobox', { name: '역할' }).fill('백엔드')
  await dialog.getByRole('button', { name: '만들기' }).click()
  await expect(dialog).toContainText('T01을 만들었어요.')
  const card = page.getByRole('region', { name: /^할 일/ }).getByRole('listitem')
  await expect(card).toContainText('결제 응답이 느린 것 고치기')

  await dialog.getByRole('button', { name: '출근시키기' }).click()
  await expect(dialog).toContainText('출근 기다리는 중')
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe('ilgaemi start T01 --project demo')

  const result = await replayStep(scenario, 0, { baseUrl: daemon.baseUrl, token: daemon.token, projectRoot: daemon.projectRoot })
  expect(result.status).toBe(200)

  await expect(dialog).toContainText('출근했어요')
  await expect(dialog).toContainText('백엔드 개미')
  await expect(dialog).not.toContainText('출근 기다리는 중')

  const newRole = page.getByRole('dialog', { name: '새 역할 1개가 왔어요' })
  await newRole.getByRole('button', { name: '나중에' }).click()
  await expect(newRole).toHaveCount(0)

  await dialog.getByRole('button', { name: '닫기', exact: true }).click()
  await expect(card).toContainText('출근했어요')
  await expect(card.getByRole('button', { name: '출근시키기' })).toHaveCount(0)

  await card.getByRole('link', { name: '결제 응답이 느린 것 고치기' }).click()
  await expect(page.getByRole('article')).toContainText('출근했어요')
  await expect(page.getByRole('button', { name: '출근시키기' })).toHaveCount(0)
  expect(await page.evaluate(() => (window as unknown as { __notReloaded?: boolean }).__notReloaded)).toBe(true)
})
