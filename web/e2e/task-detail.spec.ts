import { expect, test } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { DatabaseSync } from 'node:sqlite'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { loadScenario } from './lib/scenario.ts'

const scenario = loadScenario('task-detail')
const resultsDirectory = join(import.meta.dirname, '..', 'e2e-results', scenario.name)
const screenshotsDirectory = join(import.meta.dirname, '..', 'e2e-results', 'screenshots')

let daemon: RunningDaemon
let repository: string

function currentTree(directory: string): string {
  const index = join(mkdtempSync(join(tmpdir(), 'ilgaemi-e2e-index-')), 'index')
  const environment = { ...process.env, GIT_INDEX_FILE: index }
  execFileSync('git', ['add', '-A'], { cwd: directory, env: environment, stdio: 'ignore' })
  return execFileSync('git', ['write-tree'], { cwd: directory, env: environment }).toString().trim()
}

function seedVerifiedRun(): void {
  const database = new DatabaseSync(join(daemon.home, '.ilgaemi', 'ilgaemi.db'))
  database.exec('pragma busy_timeout = 5000')
  const insert = database.prepare(
      `insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, exit_code, test_count, grade, started_at, finished_at)
       values (?, 'demo', ?, ?, ?, 'full', 'e2e', 0, 18, 'verified', 1000, 2000)`,
  )
  const tree = currentTree(repository)
  for (const taskId of ['T09', 'T10']) {
    insert.run(`e2e-${taskId}`, taskId, repository, tree)
  }
  database.close()
}

function documentPath(id: string): string {
  const vault = join(daemon.projectRoot, 'vault', '업무')
  const name = readdirSync(vault).find((candidate) => candidate.startsWith(`${id}-`))
  if (name === undefined) {
    throw new Error(`${id} 문서를 찾지 못했어요`)
  }
  return join(vault, name)
}

function writeDocument(id: string, frontmatter: string[], body: string[]): void {
  writeFileSync(documentPath(id), ['---', ...frontmatter, '---', '', ...body, ''].join('\n'))
}

const reviewBody = [
  '# 훅 수신',
  '',
  'M1 관찰 · 크기 M',
  '',
  '## 문제',
  'Claude Code 세션이 무엇을 하는지 기록할 입구가 없다.',
  '',
  '## 해결',
  '- events와 sessions를 한 트랜잭션으로 묶어 저장 · 커밋 a1b2c3d',
  '- 확인: 고정 파일 6개 재생 계약 테스트 통과',
  '',
  '## 다음',
  '- [ ] 세션과 업무 연결',
  '',
  '## 완료 기준',
  '- [x] 원문 저장',
  '- [x] 항상 200',
  '- [ ] 고정 파일 재생 계약 테스트 통과',
]

const questionBody = [
  '# Modulith verify',
  '',
  'M1 관찰 · 크기 S',
  '',
  '## 문제',
  'Kotlin internal은 바이트코드에서 public이라 모듈 경계가 깨져도 모른다.',
  '',
  '## 의견 · 질문 있음',
  'Modulith가 Boot 4.2를 아직 공식 지원하지 않아요. 경계 검사를 어떻게 할지 정해 주세요.',
  '',
  '1. Spring Boot 4.1로 내리기',
  '2. ArchUnit으로 직접 만들기',
]

test.beforeAll(async () => {
  daemon = await startDaemon(scenario, { logDirectory: resultsDirectory })
  repository = join(daemon.projectRoot, 'review-repo')
  mkdirSync(repository, { recursive: true })
  execFileSync('git', ['init', '--quiet'], { cwd: repository })
  writeFileSync(join(repository, 'work.txt'), 'done')
  mkdirSync(join(repository, 'src'), { recursive: true })
  writeFileSync(join(repository, 'src', 'SseStreamTest.kt'), ['class SseStreamTest {', '    @Test', '    @Disabled("나중에")', '    fun reconnects() {}', '}', ''].join('\n'))
  seedVerifiedRun()
  writeDocument('T09', ['id: T09', 'schema: 1', 'state: 리뷰 대기', 'role: 백엔드', 'deps: [T07]'], reviewBody)
  writeDocument('T10', ['id: T10', 'schema: 1', 'state: 리뷰 대기', 'role: 백엔드', 'deps: [T07]'], ['# 세션과 업무 연결', '', '## 문제', '- 세션이 어느 업무인지 모른다.'])
  writeDocument('T12', ['id: T12', 'schema: 1', 'state: 질문 있음', 'role: 백엔드', 'deps: [T07]'], questionBody)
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
  test(`업무 상세 스크린샷 (${colorScheme})`, async ({ page }) => {
    await page.setViewportSize({ width: 1280, height: 1700 })
    await page.emulateMedia({ colorScheme })

    await page.goto(await daemon.openUrl('/projects/demo/tasks/T09'))
    await expect(page.getByText(/검증한 트리와 지금 트리가 같아요/)).toBeVisible()
    await expect(page.getByRole('region', { name: '변경 파일' }).getByText(/파일 2개/)).toBeVisible()
    await page.getByRole('button', { name: /SseStreamTest\.kt/ }).click()
    await expect(page.getByRole('group', { name: /SseStreamTest\.kt 변경 내용/ })).toBeVisible()
    await page.screenshot({ path: join(screenshotsDirectory, `task-detail-review-${colorScheme}.png`), fullPage: true })

    await page.goto(await daemon.openUrl('/projects/demo/tasks/T12'))
    await expect(page.getByRole('textbox', { name: '답변' })).toBeVisible()
    await page.getByRole('radio', { name: /ArchUnit/ }).check()
    await page.screenshot({ path: join(screenshotsDirectory, `task-detail-question-${colorScheme}.png`), fullPage: true })
  })
}

test('질문에 답하면 문서의 답변에 남고 업무가 할 일로 돌아간다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/projects/demo/tasks/T12'))

  await page.getByRole('radio', { name: /ArchUnit/ }).check()
  await page.getByRole('textbox', { name: '답변' }).pressSequentially('규칙은 직접 관리해요')
  await page.getByRole('button', { name: '답변 보내기' }).click()

  await expect(page.getByText('할 일', { exact: true }).first()).toBeVisible()
  await expect(page.getByRole('textbox', { name: '답변' })).toHaveCount(0)
  const saved = readFileSync(documentPath('T12'), 'utf8')
  expect(saved).toContain('## 답변')
  expect(saved).toContain('2번으로 가요. 규칙은 직접 관리해요')
})

test('상태가 그대로인 문서 본문 편집도 새로고침 없이 화면에 나타난다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/projects/demo/tasks/T05'))
  await expect(page.getByRole('heading', { level: 1, name: /T05/ })).toBeVisible()
  await page.evaluate(() => {
    ;(window as unknown as { __notReloaded: boolean }).__notReloaded = true
  })

  writeDocument('T05', ['id: T05', 'schema: 1', 'state: 할 일', 'role: 인프라', 'deps: []'], ['# GitHub Actions CI', '', '## 문제', '- 병합 전에 돌릴 검사가 없다.'])

  await expect(page.getByText('병합 전에 돌릴 검사가 없다.')).toBeVisible()
  expect(await page.evaluate(() => (window as unknown as { __notReloaded?: boolean }).__notReloaded)).toBe(true)
})

test('검증됨이고 트리가 같은 업무를 상세에서 승인하면 완료가 된다', async ({ page }) => {
  await page.goto(await daemon.openUrl('/projects/demo/tasks/T09'))

  await page.getByRole('button', { name: '승인' }).click()

  await expect(page.getByRole('button', { name: '승인' })).toHaveCount(0)
  await expect(page.getByText('완료', { exact: true }).first()).toBeVisible()
  expect(readFileSync(documentPath('T09'), 'utf8')).toContain('state: 완료')
})

test('변경 파일을 펼칠 때만 diff를 읽고 건너뛰기 표식이 추가된 줄을 보여 준다', async ({ page }) => {
  const diffRequests: string[] = []
  page.on('request', (request) => {
    if (request.url().includes('/files/diff')) {
      diffRequests.push(request.url())
    }
  })
  await page.goto(await daemon.openUrl('/projects/demo/tasks/T10'))

  const files = page.getByRole('region', { name: '변경 파일' })
  await expect(files.getByText(/파일 2개/)).toBeVisible()
  await expect(page.getByText(/건너뛰기 표식이 추가됐어요/)).toBeVisible()
  expect(diffRequests.some((url) => url.includes('work.txt'))).toBe(false)

  await page.getByRole('button', { name: '그 줄 보기' }).click()
  await expect(files.getByText('건너뛰기 추가됨')).toBeVisible()
  await expect(files.getByRole('group', { name: /SseStreamTest\.kt 변경 내용/ })).toContainText('@Disabled("나중에")')
  expect(diffRequests.some((url) => url.includes('work.txt'))).toBe(false)
})

test('검증한 뒤 파일이 바뀌면 승인을 끄고 검증 뒤 바뀜을 표시하며 다시 검증을 시작할 수 있다', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 1700 })
  writeFileSync(join(repository, 'work.txt'), 'changed after verification')
  await page.goto(await daemon.openUrl('/projects/demo/tasks/T10'))

  await expect(page.getByRole('button', { name: '승인' })).toBeDisabled()
  await expect(page.getByText(/검증한 뒤 파일 1개가 바뀌었어요/)).toBeVisible()
  await expect(page.getByRole('region', { name: '변경 파일' }).getByText('검증 뒤 바뀜')).toBeVisible()
  await page.screenshot({ path: join(screenshotsDirectory, 'task-detail-cannot-approve.png'), fullPage: true })

  await page.getByRole('button', { name: '다시 검증' }).click()

  await expect(page.getByRole('button', { name: '검증 시작함' })).toBeDisabled()
  await expect(page.getByRole('alert')).toHaveCount(0)
})
