import { expect, test, type Page } from '@playwright/test'
import { join } from 'node:path'
import { captionAndHold, showCaption } from './lib/caption.ts'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { paced, recordsVideo } from './lib/pace.ts'
import { replayStep, type ReplayTarget } from './lib/replay.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('live-office')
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
  const saved = await fetch(`${daemon.baseUrl}/api/role-characters`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json', Cookie: await daemon.directorCookie(), Origin: daemon.baseUrl },
    body: JSON.stringify({
      decisions: [
        { projectId: scenario.project.name, role: '백엔드', character: 'penguin' },
        { projectId: scenario.project.name, role: '프런트', character: 'cat' },
        { projectId: scenario.project.name, role: '테스트', character: 'shiba' },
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
  if (recordsVideo) {
    const video = page.video()
    await page.close()
    await video?.saveAs(join(import.meta.dirname, '..', 'e2e-results', 'videos', `${scenario.name}.webm`))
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

async function ask(taskId: string, reason: string): Promise<void> {
  const body = new URLSearchParams({ reason, project: scenario.project.name })
  const response = await fetch(`${daemon.baseUrl}/api/ant/tasks/${taskId}/ask`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${daemon.token}`, 'Content-Type': 'application/x-www-form-urlencoded' },
    body,
  })
  expect(response.status).toBe(200)
}

test('라이브 오피스: 출근, 일하는 중, 내 차례, 디렉터 기다림, 퇴근', async ({ page }) => {
  test.setTimeout(120_000)
  await page.goto(await daemon.openUrl('/office'))
  const bubbles = page.getByRole('list', { name: '개미 상태' })
  await expect(page.getByText('연결됨')).toBeVisible()
  await captionAndHold(page, '프로젝트 하나가 방 하나예요', 2000)

  for (const index of [0, 1, 2]) {
    await send(page, index)
  }
  await expect(bubbles.getByRole('listitem')).toHaveCount(3)
  await expect(bubbles.getByRole('listitem').filter({ hasText: '내 차례 · 입력을 기다려요' })).toHaveCount(3)

  for (const index of [3, 4, 5, 6, 7, 8]) {
    await send(page, index)
  }
  await expect(bubbles).toContainText('Bash · ./gradlew test --offline')
  await expect(bubbles).toContainText('Bash · pnpm e2e')
  await expect(bubbles.getByRole('img', { name: '일하는 중' })).toHaveCount(3)

  if (paced) {
    await showCaption(page, '질문을 남기면 "!"가 떠요')
  }
  await ask('T14', '목록이 비었을 때 무엇을 보여 줄지 정해 주세요')
  const frontend = bubbles.getByRole('listitem').filter({ hasText: '프런트 개미' })
  await expect(frontend.getByRole('img', { name: '디렉터를 기다려요' })).toBeVisible()
  if (paced) {
    await page.waitForTimeout(3500)
  }

  await send(page, 9)
  await expect(page.locator('[data-working="false"]')).toContainText('퇴근했어요')
  await captionAndHold(page, '일을 마친 개미는 퇴근해 휴게실로 가요', 1500)
})
