import { expect, test, type Page } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { cpSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { showCaption } from './lib/caption.ts'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { paced, recordsVideo } from './lib/pace.ts'
import { filesDir, loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('first-run')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)
const screenshotsDirectory = join(import.meta.dirname, '..', 'e2e-results', 'screenshots')

let daemon: RunningDaemon
let plainFolder: string

function rememberAsOpened(folder: string): void {
  const history = join(daemon.home, '.claude', 'projects', folder.replace(/[^A-Za-z0-9]/g, '-'))
  mkdirSync(history, { recursive: true })
  writeFileSync(join(history, 'session.jsonl'), '')
}

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory, registerProject: false })
  cpSync(join(filesDir, scenario.name), daemon.projectRoot, { recursive: true })
  execFileSync('git', ['init', '--quiet'], { cwd: daemon.projectRoot })
  plainFolder = join(daemon.projectRoot, '..', 'notes')
  mkdirSync(plainFolder)
  rememberAsOpened(daemon.projectRoot)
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

async function caption(page: Page, text: string, pauseMs: number): Promise<void> {
  if (paced) {
    await showCaption(page, text)
    await page.waitForTimeout(pauseMs)
  }
}

async function screenshot(page: Page, name: string): Promise<void> {
  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme, reducedMotion: 'reduce' })
    await page.screenshot({ path: join(screenshotsDirectory, `setup-${name}-${colorScheme}.png`), fullPage: true })
  }
  await page.emulateMedia({ colorScheme: 'light', reducedMotion: 'no-preference' })
}

test('빈 상태에서 화면만으로 프로젝트를 등록하고 훅을 설치한 뒤 세 질문에 답한다', async ({ page }) => {
  test.info().annotations.push({ type: 'gif', description: scenario.name })
  await page.goto(await daemon.openUrl('/'))

  await expect(page).toHaveURL(/\/setup$/)
  await expect(page.getByRole('heading', { name: '일개미를 시작해요' })).toBeVisible()
  await expect(page.getByText('연결됨')).toBeVisible()
  await expect(page.getByRole('radio', { name: daemon.projectRoot })).toBeVisible()
  await screenshot(page, '1-project')
  await caption(page, '최근에 연 폴더에서 프로젝트를 골라요', 2500)

  await page.getByRole('textbox', { name: '또는 경로 붙여넣기' }).fill(plainFolder)
  await page.getByRole('button', { name: '다음' }).click()
  const dialog = page.getByRole('dialog', { name: 'git 저장소가 아니에요' })
  await expect(dialog).toContainText('git init')
  await screenshot(page, '2-git-dialog')
  await dialog.getByRole('button', { name: '닫기' }).click()

  await page.getByRole('textbox', { name: '또는 경로 붙여넣기' }).fill('')
  await page.getByRole('radio', { name: daemon.projectRoot }).check()
  await page.getByRole('button', { name: '다음' }).click()
  await expect(page.getByRole('radio', { name: /프로젝트 밖/ })).toBeChecked()
  await screenshot(page, '3-vault')
  await caption(page, '문서 위치는 기본값이 골라져 있어요', 2000)
  await page.getByRole('button', { name: '다음' }).click()

  await expect(page.getByRole('textbox', { name: '빠른 검사' })).toHaveValue(/pnpm/)
  await screenshot(page, '4-checks')
  await caption(page, '찾은 검사 명령을 그대로 써요', 2000)
  await page.getByRole('button', { name: '이대로 쓰기' }).click()

  await expect(page.getByRole('checkbox', { name: /^기록/ })).toBeDisabled()
  await page.getByRole('button', { name: /더할 내용 보기/ }).click()
  await expect(page.getByLabel('더할 내용')).toContainText('SessionStart')
  await expect(page.getByLabel('더할 내용')).not.toContainText(daemon.token)
  await screenshot(page, '5-hooks')
  await caption(page, '더할 내용을 보고 훅을 설치해요', 2500)
  await page.getByRole('button', { name: '설치' }).click()

  await page.getByRole('textbox', { name: '무엇을 만드나요?' }).fill('작은 할 일 앱')
  await page.getByRole('textbox', { name: '꼭 지킬 것은?' }).fill('오프라인에서도 동작')
  await screenshot(page, '6-direction')
  await caption(page, '세 질문에 답하면 첫 업무가 만들어져요', 2500)
  await page.getByRole('button', { name: '첫 업무 만들기' }).click()

  await expect(page.getByText('준비됐어요. 첫 업무 T01을 개미에게 맡겨 보세요.')).toBeVisible()
  await expect(page.getByText('ilgaemi start T01')).toBeVisible()
  await screenshot(page, '7-finished')
  await caption(page, '준비가 끝났어요', 2000)

  const config = readFileSync(join(daemon.home, '.ilgaemi', 'config.yml'), 'utf8')
  expect(config).toContain(daemon.projectRoot)
  expect(config).toContain('~/ilgaemi/project')
  expect(readFileSync(join(daemon.home, '.ilgaemi', 'claude-settings.json'), 'utf8')).toContain('SessionStart')
  const task = readFileSync(join(daemon.home, 'ilgaemi', 'project', '업무', 'T01-방향-문서-초안.md'), 'utf8')
  expect(task).toContain('작은 할 일 앱')
  expect(task).toContain('오프라인에서도 동작')

  await page.getByRole('link', { name: '홈으로' }).click()
  await expect(page).toHaveURL(/\/$/)
  await expect(page.getByRole('heading', { name: '홈', level: 1 })).toBeVisible()

  await page.getByRole('link', { name: '설정' }).click()
  await expect(page.getByRole('heading', { name: '설정', level: 1 })).toBeVisible()
  await screenshot(page, '8-settings')
  await page.getByRole('button', { name: '검사 명령 바꾸기' }).click()
  await page.getByRole('textbox', { name: '빠른 검사' }).fill('pnpm lint')
  await page.getByRole('button', { name: '저장' }).click()
  await expect(page.getByText('pnpm lint')).toBeVisible()
  expect(readFileSync(join(daemon.home, '.ilgaemi', 'config.yml'), 'utf8')).toContain('lint')

  const second = join(daemon.projectRoot, '..', 'second')
  mkdirSync(second)
  execFileSync('git', ['init', '--quiet'], { cwd: second })
  await page.getByRole('button', { name: '프로젝트 더하기' }).click()
  await page.getByRole('textbox', { name: '또는 경로 붙여넣기' }).fill(second)
  await page.getByRole('button', { name: '다음' }).click()
  await page.getByRole('button', { name: '다음' }).click()
  await page.getByRole('button', { name: '이대로 쓰기' }).click()
  await expect(page.getByRole('textbox', { name: '무엇을 만드나요?' })).toBeVisible()

  await page.getByRole('link', { name: /^홈/ }).click()
  const inbox = page.getByRole('region', { name: '나에게 온 일' })
  await expect(inbox.getByRole('listitem')).toHaveCount(1)
  await expect(inbox).toContainText('방향 질문에 답하기')
  await expect(inbox).toContainText('second')
  await inbox.getByRole('button', { name: '답하기' }).click()
  await inbox.getByRole('textbox', { name: '무엇을 만드나요?' }).fill('두 번째 앱')
  await screenshot(page, '9-home-direction')
  await inbox.getByRole('button', { name: '답 보내기' }).click()
  await expect(inbox).toContainText('지금은 할 게 없어요')
  expect(readFileSync(join(daemon.home, 'ilgaemi', 'second', '업무', 'T01-방향-문서-초안.md'), 'utf8')).toContain('두 번째 앱')
})
