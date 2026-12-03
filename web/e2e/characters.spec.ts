import { expect, test, type Page } from '@playwright/test'
import { join } from 'node:path'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { replayStep, type ReplayTarget } from './lib/replay.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('two-sessions')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', 'characters')
const screenshots = join(import.meta.dirname, '..', 'e2e-results', 'screenshots')

let daemon: RunningDaemon
let target: ReplayTarget

test.beforeEach(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
  target = { baseUrl: daemon.baseUrl, token: daemon.token, projectRoot: daemon.projectRoot }
})

test.afterEach(async ({}, testInfo) => {
  try {
    if (testInfo.status !== testInfo.expectedStatus) {
      await testInfo.attach('server.log', { path: daemon.logFile })
    }
  } finally {
    await daemon.stop()
  }
})

async function startBothSessions(): Promise<void> {
  for (const stepIndex of [0, 1]) {
    const result = await replayStep(scenario, stepIndex, target)
    expect(result.status, scenario.steps[stepIndex]?.label).toBe(200)
  }
}

async function chooseFor(page: Page, role: string, label: string): Promise<void> {
  await page.getByRole('group', { name: `${role} 캐릭터` }).getByRole('button', { name: label }).click()
}

for (const colorScheme of ['light', 'dark'] as const) {
  test(`처음 보는 역할이 생기면 모달 하나에 모여 뜨고 고른 캐릭터가 세션 목록에 보인다 (${colorScheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme })
    await page.goto(await daemon.openUrl('/sessions'))
    await expect(page.getByText('연결된 세션이 없어요')).toBeVisible()

    await startBothSessions()

    const dialog = page.getByRole('dialog', { name: '새 역할 2개가 왔어요' })
    await expect(dialog).toBeVisible()
    await expect(dialog.getByRole('group', { name: '백엔드 캐릭터' }).getByRole('button')).toHaveText(['고양이', '펭귄', '시바'])
    await expect.poll(() => dialog.locator('[data-character]').first().evaluate((face) => getComputedStyle(face).backgroundImage)).toContain('office-sheet')
    await chooseFor(page, '백엔드', '시바')
    await page.screenshot({ path: join(screenshots, `characters-dialog-${colorScheme}.png`), fullPage: true })
    await dialog.getByRole('button', { name: '저장' }).click()
    await expect(dialog).toBeHidden()

    const working = page.getByRole('region', { name: '일하는 중' })
    const backend = working.getByRole('listitem').filter({ hasText: '백엔드 개미' })
    const frontend = working.getByRole('listitem').filter({ hasText: '프런트 개미' })
    await expect(backend.locator('[data-character="shiba"]')).toHaveCount(1)
    await expect(frontend.locator('[data-character="penguin"]')).toHaveCount(1)
    await page.screenshot({ path: join(screenshots, `characters-sessions-${colorScheme}.png`), fullPage: true })

    await page.reload()
    await expect(page.getByRole('region', { name: '일하는 중' })).toBeVisible()
    await expect(page.getByRole('dialog')).toHaveCount(0)
  })
}

test('나중에를 누르면 기본 캐릭터로 일하고 다시 묻지 않으며 오피스에서 바꿀 수 있다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/sessions'))
  await startBothSessions()
  const dialog = page.getByRole('dialog', { name: '새 역할 2개가 왔어요' })
  await dialog.getByRole('button', { name: '나중에' }).click()
  await expect(dialog).toBeHidden()

  const working = page.getByRole('region', { name: '일하는 중' })
  await expect(working.getByRole('listitem').filter({ hasText: '백엔드 개미' }).locator('[data-character="cat"]')).toHaveCount(1)
  await expect(working.getByRole('listitem').filter({ hasText: '프런트 개미' }).locator('[data-character="penguin"]')).toHaveCount(1)
  await page.reload()
  await expect(page.getByRole('region', { name: '일하는 중' })).toBeVisible()
  await expect(page.getByRole('dialog')).toHaveCount(0)

  await page.goto(await daemon.openUrl('/office'))
  await page.getByRole('list', { name: '역할 캐릭터' }).getByRole('button', { name: /백엔드 개미/ }).click()
  await chooseFor(page, '백엔드', '펭귄')
  await page.getByRole('dialog', { name: '백엔드 캐릭터 바꾸기' }).getByRole('button', { name: '저장' }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)

  await page.goto(await daemon.openUrl('/sessions'))
  await expect(page.getByRole('region', { name: '일하는 중' }).getByRole('listitem').filter({ hasText: '백엔드 개미' }).locator('[data-character="penguin"]')).toHaveCount(1)
})
