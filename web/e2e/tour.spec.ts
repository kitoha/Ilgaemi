import { expect, test, type Locator, type Page } from '@playwright/test'
import { join } from 'node:path'
import { captionAndHold } from './lib/caption.ts'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { paced, recordsVideo } from './lib/pace.ts'
import { replayStep, type ReplayTarget } from './lib/replay.ts'
import { loadScenario } from './lib/scenario.ts'
import { createVerifiedRepository, openDatabase } from './lib/seed.ts'

const scenario = loadScenario('tour')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)
const MINUTE = 60_000

let daemon: RunningDaemon
let target: ReplayTarget

function seedTransitions(): void {
  const now = Date.now()
  const database = openDatabase(daemon)
  const transition = database.prepare(
    `insert into task_transitions (project_id, task_id, from_state, to_state, actor, reason, at) values ('demo', ?, ?, ?, ?, ?, ?)`,
  )
  transition.run('T08', '리뷰 대기', '완료', 'director', '검증한 트리 그대로 승인했어요', now - 40 * MINUTE)
  transition.run('T12', '할 일', '질문 있음', 'session', 'Modulith가 Boot 4.2를 아직 공식 지원하지 않아요', now - 25 * MINUTE)
  transition.run('T09', '진행 중', '리뷰 대기', 'session', null, now - 5 * MINUTE)
  database.close()
}

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
  target = { baseUrl: daemon.baseUrl, token: daemon.token, projectRoot: daemon.projectRoot }
  const installed = await fetch(`${daemon.baseUrl}/api/admin/install-hooks`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${daemon.directorToken}` },
  })
  expect(installed.status).toBe(200)
  createVerifiedRepository(daemon, 'T09', join(daemon.projectRoot, 'verdict-repo-T09'))
  seedTransitions()
  const saved = await fetch(`${daemon.baseUrl}/api/role-characters`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json', Cookie: await daemon.directorCookie(), Origin: daemon.baseUrl },
    body: JSON.stringify({
      decisions: [
        { projectId: scenario.project.name, role: '백엔드', character: 'penguin' },
        { projectId: scenario.project.name, role: '프런트', character: 'cat' },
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

async function send(stepIndex: number): Promise<void> {
  const result = await replayStep(scenario, stepIndex, target)
  expect(result.status).toBe(200)
  if (paced) {
    await new Promise((resolve) => setTimeout(resolve, scenario.steps[stepIndex]?.pauseMs))
  }
}

async function scrollTo(page: Page, element: Locator): Promise<void> {
  await element.evaluate((node, behavior) => node.scrollIntoView({ behavior, block: 'center' }), paced ? ('smooth' as const) : ('instant' as const))
  if (paced) {
    await page.waitForTimeout(700)
  }
}

function menu(page: Page, name: string): Locator {
  return page.getByRole('navigation', { name: '주요 메뉴' }).getByRole('link', { name })
}

test('둘러보기: 홈, 세션, 업무 보드, 판정 카드, 기록, 라이브 오피스', async ({ page }) => {
  test.setTimeout(180_000)
  await page.goto(await daemon.openUrl('/'))
  const inbox = page.getByRole('region', { name: '나에게 온 일' })
  await expect(inbox.getByRole('listitem')).toHaveCount(2)
  await captionAndHold(page, '홈: 질문과 판정할 일이 "나에게 온 일"에 모여요', 3500)

  const activity = page.getByRole('region', { name: '활동' })
  await scrollTo(page, activity)
  for (const index of scenario.steps.keys()) {
    await send(index)
  }
  await expect(activity).toContainText('커밋 0bef0a7')
  await captionAndHold(page, '개미가 한 일이 활동으로 실시간 쌓여요', 2500)

  await menu(page, '세션').click()
  const working = page.getByRole('region', { name: '일하는 중' })
  await expect(working.getByRole('listitem')).toHaveCount(2)
  await captionAndHold(page, '세션: 어느 개미가 어떤 업무를 하는지', 3500)

  await menu(page, '업무').click()
  await expect(page.getByRole('link', { name: '훅 수신' })).toBeVisible()
  await captionAndHold(page, '업무 보드: 일곱 상태를 네 칸으로 봐요', 3500)

  await page.getByRole('link', { name: '훅 수신' }).click()
  await expect(page.getByRole('heading', { level: 1, name: /T09/ })).toBeVisible()
  await expect(page.getByRole('button', { name: '승인', exact: true })).toBeEnabled()
  await captionAndHold(page, '판정 카드: 무엇을 해결했는지', 3000)
  await scrollTo(page, page.getByRole('region', { name: '근거 (기계가 확인)' }))
  await captionAndHold(page, '바뀐 곳과 기계가 확인한 근거', 3000)
  await scrollTo(page, page.getByRole('button', { name: '승인', exact: true }))
  await captionAndHold(page, '승인 · 반려 · 다음 일 · 방향 고치기 중 하나를 골라요', 3500)

  await menu(page, '기록').click()
  await expect(page.getByRole('heading', { name: '업무 기록' })).toBeVisible()
  await captionAndHold(page, '기록: 상태가 바뀐 이유가 모두 남아요', 3500)

  await menu(page, '오피스').click()
  await expect(page.getByRole('list', { name: '개미 상태' }).getByRole('listitem')).toHaveCount(2)
  await captionAndHold(page, '라이브 오피스: 일하는 개미가 책상에 앉아 있어요', 5000)
})
