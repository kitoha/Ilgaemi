import { expect, test, type Locator, type Page } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { cpSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { captionAndHold } from './lib/caption.ts'
import { createSessionRepositories, startDaemon, writeTaskDocuments, type RunningDaemon } from './lib/daemon.ts'
import { paced, recordsVideo } from './lib/pace.ts'
import { replayStep } from './lib/replay.ts'
import { filesDir, loadScenario } from './lib/scenario.ts'
import { createVerifiedRepository } from './lib/seed.ts'

const scenario = loadScenario('phase2-tour')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)
const TYPING_DELAY_MS = 60

let daemon: RunningDaemon
let repository: string

test.use({ permissions: ['clipboard-read', 'clipboard-write'] })

function rememberAsOpened(folder: string): void {
  const history = join(daemon.home, '.claude', 'projects', folder.replace(/[^A-Za-z0-9]/g, '-'))
  mkdirSync(history, { recursive: true })
  writeFileSync(join(history, 'session.jsonl'), '')
}

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory, registerProject: false })
  repository = join(daemon.home, 'work', scenario.project.name)
  cpSync(join(filesDir, 'first-run'), repository, { recursive: true })
  execFileSync('git', ['init', '--quiet'], { cwd: repository })
  rememberAsOpened(repository)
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

async function type(field: Locator, text: string): Promise<void> {
  await field.pressSequentially(text, { delay: paced ? TYPING_DELAY_MS : 0 })
}

async function scrollTo(page: Page, target: Locator): Promise<void> {
  await target.evaluate((element, behavior) => element.scrollIntoView({ behavior, block: 'center' }), paced ? ('smooth' as const) : ('instant' as const))
  if (paced) {
    await page.waitForTimeout(700)
  }
}

async function send(stepIndex: number): Promise<void> {
  const result = await replayStep(scenario, stepIndex, { baseUrl: daemon.baseUrl, token: daemon.token, projectRoot: repository })
  expect(result.status).toBe(200)
  if (paced) {
    await new Promise((resolve) => setTimeout(resolve, scenario.steps[stepIndex]?.pauseMs))
  }
}

async function postponeNewRole(page: Page): Promise<void> {
  const newRole = page.getByRole('dialog', { name: /새 역할/ })
  await expect(newRole).toBeVisible()
  await newRole.getByRole('button', { name: '나중에' }).click()
  await expect(newRole).toHaveCount(0)
}

function vaultDirectory(): string {
  return join(daemon.home, 'ilgaemi', scenario.project.name)
}

function documentText(taskId: string): string {
  const directory = join(vaultDirectory(), '업무')
  const name = readdirSync(directory).find((candidate) => candidate.startsWith(`${taskId}-`))
  return readFileSync(join(directory, String(name)), 'utf8')
}

async function firstRun(page: Page): Promise<void> {
  await page.goto(await daemon.openUrl('/'))
  await expect(page).toHaveURL(/\/setup$/)
  const project = page.getByRole('radio', { name: repository })
  await expect(project).toBeVisible()
  await captionAndHold(page, '처음 실행: 최근에 연 폴더에서 프로젝트를 골라요', 2500)
  await project.check()
  await page.getByRole('button', { name: '다음' }).click()

  await expect(page.getByRole('radio', { name: /프로젝트 밖/ })).toBeChecked()
  await captionAndHold(page, '문서 위치는 기본값이 골라져 있어요', 2000)
  await page.getByRole('button', { name: '다음' }).click()

  await expect(page.getByRole('textbox', { name: '빠른 검사' })).toHaveValue(/pnpm/)
  await captionAndHold(page, '찾은 검사 명령을 그대로 써요', 2500)
  await page.getByRole('button', { name: '이대로 쓰기' }).click()

  await expect(page.getByRole('checkbox', { name: /^기록/ })).toBeDisabled()
  await captionAndHold(page, '훅은 묶음으로 골라요', 3000)
  await page.getByRole('button', { name: '설치' }).click()

  const building = page.getByRole('textbox', { name: '무엇을 만드나요?' })
  await captionAndHold(page, '방향 질문 세 개에 답해요', 500)
  await type(building, '개미들의 일을 보는 화면')
  await type(page.getByRole('textbox', { name: '꼭 지킬 것은?' }), '기록은 내 컴퓨터에만')
  await type(page.getByRole('textbox', { name: '하지 않을 것은?' }), '코드를 대신 병합하지 않기')
  await captionAndHold(page, '방향 질문 세 개에 답해요', 1500)
  await page.getByRole('button', { name: '첫 업무 만들기' }).click()

  await expect(page.getByText('준비됐어요. 첫 업무 T01을 개미에게 맡겨 보세요.')).toBeVisible()
  await captionAndHold(page, '준비 끝. 첫 업무가 만들어졌어요', 2500)
}

async function homeWithLiveActivity(page: Page): Promise<void> {
  writeTaskDocuments(vaultDirectory(), scenario.tasks)
  createSessionRepositories(repository, scenario.sessions)
  createVerifiedRepository(daemon, 'T09', join(repository, 'verdict-repo-T09'))
  createVerifiedRepository(daemon, 'T10', join(repository, 'verdict-repo-T10'))

  await page.getByRole('link', { name: '홈으로' }).click()
  const inbox = page.getByRole('region', { name: '나에게 온 일' })
  await expect(inbox.getByRole('listitem')).toHaveCount(3)
  await scrollTo(page, page.getByRole('heading', { name: '홈', level: 1 }))
  await captionAndHold(page, '며칠 뒤의 홈: 질문과 판정이 "나에게 온 일"에 모여요', 3500)

  const activity = page.getByRole('region', { name: '활동' })
  await scrollTo(page, activity)
  await captionAndHold(page, '개미가 일하면 활동이 실시간으로 쌓여요', 1000)
  await send(0)
  await postponeNewRole(page)
  await send(1)
  await postponeNewRole(page)
  await expect(activity).toContainText('pnpm build')
  await scrollTo(page, activity)
  await send(2)
  await send(3)
  await expect(activity).toContainText('고침')
  await send(4)
  await expect(activity).toContainText('커밋 0bef0a7')
  await scrollTo(page, activity)
  await captionAndHold(page, '명령, 실패, 파일 수정, 커밋이 새로고침 없이 보여요', 3000)
}

async function createTaskAndStart(page: Page): Promise<void> {
  const create = page.getByRole('button', { name: '+ 새 업무' })
  await scrollTo(page, create)
  await create.click()
  const dialog = page.getByRole('dialog', { name: '새 업무' })
  await captionAndHold(page, '새 업무는 한 줄이면 돼요', 500)
  await type(dialog.getByRole('textbox', { name: '무엇을 할까요?' }), '알림이 두 번 오는 것 고치기')
  await captionAndHold(page, '새 업무는 한 줄이면 돼요', 1000)
  await dialog.getByRole('button', { name: '만들기' }).click()
  await expect(dialog).toContainText('T32를 만들었어요.')
  await captionAndHold(page, '출근시키기를 누르면 명령이 복사돼요', 2000)

  await dialog.getByRole('button', { name: '출근시키기' }).click()
  await expect(dialog).toContainText('출근 기다리는 중')
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe('ilgaemi start T32 --project demo')
  await captionAndHold(page, '터미널에 붙여넣을 때까지 "출근 기다리는 중"', 3500)

  await send(5)
  await expect(dialog).toContainText('출근했어요')
  await captionAndHold(page, '세션이 연결되면 "출근했어요"', 3000)
  await dialog.getByRole('button', { name: '닫기', exact: true }).click()
}

async function answerQuestion(page: Page): Promise<void> {
  const inbox = page.getByRole('region', { name: '나에게 온 일' })
  const option = inbox.getByRole('button', { name: '2. ArchUnit으로 직접 만들기' })
  await scrollTo(page, option)
  await captionAndHold(page, '질문은 홈에서 바로 골라 답해요', 3000)
  await option.click()
  await expect(page.getByText('답했어요. T12는 할 일로 돌아갔어요.')).toBeVisible()
  await captionAndHold(page, '답하면 업무가 할 일로 돌아가요', 2500)
}

async function judge(page: Page): Promise<void> {
  await page.getByRole('link', { name: 'T09 훅 수신 판정하기' }).click()
  await expect(page.getByRole('heading', { level: 1, name: /T09/ })).toBeVisible()
  await expect(page.getByRole('region', { name: '해결' })).toContainText('한 트랜잭션으로 묶어 저장')
  await captionAndHold(page, '판정 카드: 무엇을 해결했는지', 3000)
  await scrollTo(page, page.getByRole('region', { name: '근거 (기계가 확인)' }))
  await captionAndHold(page, '바뀐 곳과, 기계가 확인한 근거', 4000)

  const rework = page.getByRole('button', { name: '고쳐 오기' })
  await scrollTo(page, rework)
  await rework.click()
  const dialog = page.getByRole('dialog', { name: 'T09 고쳐 오기' })
  await captionAndHold(page, '고쳐 오기: 메모를 남겨요', 500)
  await type(dialog.getByRole('textbox', { name: '메모' }), '실패 경로 테스트를 더해 주세요')
  await captionAndHold(page, '고쳐 오기: 메모를 남겨요', 1500)
  await dialog.getByRole('button', { name: '고쳐 오기' }).click()
  await expect(page.getByText('고쳐 오라고 돌려보냈어요')).toBeVisible()
  await scrollTo(page, page.getByText('고쳐 오라고 돌려보냈어요'))
  expect(documentText('T09')).toContain('실패 경로 테스트를 더해 주세요')
  await captionAndHold(page, '메모는 업무 문서에 남아 다음 개미가 읽어요', 2500)

  await page.getByRole('link', { name: '다음 판정 T10' }).click()
  const approve = page.getByRole('button', { name: '승인', exact: true })
  await expect(approve).toBeEnabled()
  await captionAndHold(page, '다음 판정 업무로 바로 넘어가요', 2500)
  await scrollTo(page, approve)
  await captionAndHold(page, '근거가 맞으면 승인', 2000)
  await approve.click()
  await expect(page.getByText('승인했어요')).toBeVisible()
  expect(documentText('T10')).toContain('state: 완료')
  await scrollTo(page, page.getByText('승인했어요'))
  await captionAndHold(page, '승인은 판정만 기록해요. 병합은 직접 해요', 3000)
}

async function wrapUp(page: Page): Promise<void> {
  await page.getByRole('link', { name: '홈으로' }).click()
  const daily = page.getByRole('button', { name: '오늘 정리' })
  await expect(daily).toBeVisible()
  await captionAndHold(page, '하루를 마칠 때 "오늘 정리"', 1500)
  await daily.click()
  const summary = page.getByRole('dialog', { name: '오늘 정리' })
  await expect(summary).toContainText('일지를 만들었어요.')
  await captionAndHold(page, '일지가 만들어지고 바로 읽어요', 4500)
  await summary.getByRole('button', { name: '닫기' }).click()

  await page.getByRole('button', { name: '방향 점검' }).click()
  const check = page.getByRole('dialog', { name: '방향 점검' })
  await expect(check).toContainText('방향 점검 업무를 만들었어요.')
  await expect(check.getByRole('button', { name: '출근시키기' })).toBeVisible()
  await captionAndHold(page, '"방향 점검"은 점검 업무를 만들어 개미에게 맡겨요', 4000)
}

test('2판 둘러보기: 첫 실행부터 오늘 정리까지', async ({ page }) => {
  test.setTimeout(240_000)
  await firstRun(page)
  await homeWithLiveActivity(page)
  await createTaskAndStart(page)
  await answerQuestion(page)
  await judge(page)
  await wrapUp(page)
})
