import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import type { TaskDetail } from '../board/columns'
import reviewBody from '../../../e2e/scenarios/documents/hook-receipt-review.md?raw'
import diffText from '../../test/fixtures/skipped-test.diff?raw'
import { TaskDetailPage } from './TaskDetailPage'
import { taskDetail, type TaskDetailOverrides } from '../../test/taskDetail'
import { verdictCardOf } from '../../test/verdictCard'

const defaultVerifications = [{ id: 'v1', kind: 'full', grade: 'verified', treeHash: '3f9a1c2d', exitCode: 0, testCount: 18, startedAt: 2_000, finishedAt: 3_000 }] as TaskDetail['verifications']

function detail(overrides: { state?: string; grade?: string | null; same?: boolean; body?: string; question?: TaskDetail['question']; verifications?: TaskDetail['verifications']; approval?: TaskDetail['task']['approval'] } = {}): TaskDetail {
  const { state = '리뷰 대기', grade = 'verified', same = true, body = reviewBody, question = null, verifications = defaultVerifications, approval } = overrides
  return taskDetail({
    state,
    grade,
    task: { deps: [{ id: 'T07', title: '부트', state: '완료' }], waitingSince: Date.now() - 3 * 3_600_000, ...(approval === undefined ? {} : { approval }) },
    body,
    question,
    waitingTasks: [{ id: 'T10', title: null, state: null }],
    transitions: [{ from: '할 일', to: '진행 중', actor: 'ant', reason: null, at: 1_000 }],
    verifications,
    tree: { verified: '3f9a1c2d', current: same ? '3f9a1c2d' : 'ffffffff', same },
    gradeVerificationId: 'v1',
  } as TaskDetailOverrides)
}

interface Server {
  calls: { url: string; body: unknown }[]
  current: TaskDetail
}

function serve(initial: TaskDetail, handlers: Record<string, () => Response> = {}): Server {
  const server: Server = { calls: [], current: initial }
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init?: RequestInit) => {
      if (init?.method === 'POST') {
        server.calls.push({ url, body: init.body === undefined ? null : JSON.parse(String(init.body)) })
        const action = url.split('?')[0]?.split('/').pop() ?? ''
        const handler = handlers[action]
        if (handler !== undefined) {
          return Promise.resolve(handler())
        }
        return Promise.resolve(new Response(JSON.stringify(server.current)))
      }
      if (url.startsWith('/api/tasks/T09/verdict-card')) {
        return Promise.resolve(new Response(JSON.stringify(verdictCardOf(server.current))))
      }
      if (url.startsWith('/api/sessions')) {
        return Promise.resolve(
          new Response(JSON.stringify({ sessions: [{ id: '7f3a2c9999', projectId: 'ilgaemi', state: 'ended', taskId: 'T09', branch: 'ilgaemi/T09', startedAt: '2026-12-01T00:00:00Z' }] })),
        )
      }
      if (url.startsWith('/api/tasks/T09/files')) {
        return Promise.resolve(new Response(JSON.stringify({ projectId: 'ilgaemi', taskId: 'T09', files: [] })))
      }
      if (url.startsWith('/api/tasks/T09')) {
        return Promise.resolve(new Response(JSON.stringify(server.current)))
      }
      return Promise.resolve(new Response(JSON.stringify({ title: '없음', status: 404 }), { status: 404 }))
    }),
  )
  return server
}

function renderDetail(taskId = 'T09') {
  render(
    <QueryClientProvider client={createQueryClient()}>
      <MemoryRouter initialEntries={[`/projects/ilgaemi/tasks/${taskId}`]}>
        <Routes>
          <Route path="/projects/:projectId/tasks/:taskId" element={<TaskDetailPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

describe('업무 상세', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('머리에 상태·등급·문서 경로와 ID·제목을 보이고 제목으로 포커스를 옮긴다', async () => {
    serve(detail())
    renderDetail()

    const title = await screen.findByRole('heading', { level: 1, name: /T09\s+훅 수신/ })
    expect(title).toHaveFocus()
    expect(screen.getByText('판정 대기')).toBeInTheDocument()
    expect(screen.getByText('검사 통과')).toBeInTheDocument()
    expect(screen.getByText('M1 관찰 · 크기 M')).toBeInTheDocument()
    expect(screen.getByText('vault/업무/T09-훅-수신.md')).toBeInTheDocument()
  })

  it('문제·해결·확인·다음·완료 기준을 보이고 확인은 개미가 적음과 기계가 확인으로 나눈다', async () => {
    serve(detail())
    renderDetail()

    await screen.findByRole('heading', { name: '문제' })
    expect(screen.getByText('Claude Code 세션이 무엇을 하는지 기록할 입구가 없다.')).toBeInTheDocument()
    expect(within(screen.getByRole('article', { name: '업무 문서' })).getByLabelText('커밋 a1b2c3d')).toBeInTheDocument()
    expect(screen.getByText('개미가 적음').nextElementSibling).toHaveTextContent('확인 고정 파일 6개 재생 계약 테스트 통과')
    expect(screen.getByText('기계가 확인').nextElementSibling).toHaveTextContent('검사 통과 · 테스트 18개')
    expect(screen.getByRole('heading', { name: '다음' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: '완료 기준' }).parentElement).toHaveTextContent('2 / 3')
  })

  it('오른쪽에 담당·선행 업무·브랜치·세션·기다리는 업무·기다린 시간과 진행 기록을 보인다', async () => {
    serve(detail())
    renderDetail()

    const info = await screen.findByRole('region', { name: '업무 정보' })
    expect(within(info).getByText('백엔드 개미')).toBeInTheDocument()
    expect(within(info).getByRole('link', { name: /T07 끝/ })).toHaveAttribute('href', '/projects/ilgaemi/tasks/T07')
    expect(await within(info).findByText('ilgaemi/T09')).toBeInTheDocument()
    expect(within(info).getByText('7f3a2c')).toBeInTheDocument()
    expect(within(info).getByRole('link', { name: 'T10' })).toBeInTheDocument()
    expect(within(info).getByText('3시간')).toBeInTheDocument()
    const timeline = screen.getByRole('region', { name: '진행 기록' })
    expect(within(timeline).getByText('착수')).toBeInTheDocument()
    expect(within(timeline).getByText('전체 검증 통과')).toBeInTheDocument()
  })

  it('검증됨이고 트리가 같으면 승인할 수 있고 누르면 승인 요청을 보낸다', async () => {
    const user = userEvent.setup()
    const server = serve(detail())
    renderDetail()

    expect(await screen.findByText('검사한 코드와 지금 코드가 같아요 · 3f9a1c2')).toBeInTheDocument()
    expect(screen.getByText('승인은 판정만 기록해요. 코드 병합은 직접 하세요.')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '승인' }))

    expect(await screen.findByText('승인했어요')).toBeInTheDocument()
    expect(screen.getByText('판정만 기록했어요. 코드는 아직 병합되지 않았으니 직접 병합해 주세요.')).toBeInTheDocument()
    expect(server.calls.some((call) => call.url.includes('/approve'))).toBe(true)
  })

  it('검증 뒤 파일이 바뀌었으면 승인 버튼을 끄고 이유를 보인다', async () => {
    serve(detail({ same: false, approval: { blockedReason: '검증한 뒤 파일이 바뀌었어요. 다시 검증해야 승인할 수 있어요.' } }))
    renderDetail()

    expect(await screen.findByRole('button', { name: '승인' })).toBeDisabled()
    expect(screen.getByRole('status')).toHaveTextContent('검증한 뒤 파일이 바뀌었어요')
    expect(screen.getByRole('button', { name: '고쳐 오기' })).toBeEnabled()
    expect(screen.getByRole('button', { name: '방향 고치기' })).toBeEnabled()
  })

  it('테스트 수가 줄어든 업무는 새 기준을 알리고 승인할 수 있다', async () => {
    serve(detail({ grade: 'insufficient', approval: { blockedReason: null, newTestBaseline: 3 } }))
    renderDetail()

    expect(await screen.findByText('승인하면 테스트 3개가 새 기준이 돼요.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '승인' })).toBeEnabled()
  })

  it('근거 부족 등급이면 승인 버튼을 끈다', async () => {
    serve(detail({ grade: 'insufficient', approval: { blockedReason: '근거 부족이라 승인할 수 없어요.' } }))
    renderDetail()

    expect(await screen.findByRole('button', { name: '승인' })).toBeDisabled()
    expect(screen.getByText('근거 부족')).toBeInTheDocument()
  })

  it('판정 대기가 아니면 판정 카드와 버튼이 없다', async () => {
    serve(detail({ state: '진행 중', grade: null }))
    renderDetail()

    await screen.findByRole('heading', { level: 1 })
    expect(screen.queryByRole('button', { name: '승인' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '고쳐 오기' })).not.toBeInTheDocument()
    expect(screen.queryByText('자세한 근거')).not.toBeInTheDocument()
  })

  it('개미가 맡을 수 있는 업무의 머리에는 출근 버튼이 있다', async () => {
    serve(detail({ state: '막힘', grade: null }))
    renderDetail()

    expect(await screen.findByRole('button', { name: '출근시키기' })).toBeEnabled()
  })

  it('리뷰 대기 업무에는 출근 버튼이 없다', async () => {
    serve(detail())
    renderDetail()

    await screen.findByRole('button', { name: '승인' })
    expect(screen.queryByRole('button', { name: '출근시키기' })).not.toBeInTheDocument()
  })

  it.each([
    ['고쳐 오기', '/reject', '메모는 업무 문서에 남고 다음 개미가 먼저 읽어요.', '고쳐 오라고 돌려보냈어요'],
    ['방향 고치기', '/redirect', '메모가 방향 문서에도 붙어서 앞으로 모든 개미가 읽어요.', '방향을 고치고 돌려보냈어요'],
  ])('%s는 메모가 있어야 보낼 수 있고 분류 칩과 메모를 함께 보낸다', async (verdict, path, hint, done) => {
    const user = userEvent.setup()
    const server = serve(detail())
    renderDetail()

    await user.click(await screen.findByRole('button', { name: verdict }))
    const dialog = screen.getByRole('dialog', { name: `T09 ${verdict}` })
    expect(dialog).toHaveTextContent(hint)
    expect(within(dialog).getByRole('button', { name: verdict })).toBeDisabled()
    await user.click(within(dialog).getByRole('button', { name: '설계와 다름' }))
    await user.type(within(dialog).getByRole('textbox', { name: '메모' }), '설계 3절과 달라요')
    server.current = detail({ state: '할 일', grade: null })
    await user.click(within(dialog).getByRole('button', { name: verdict }))

    expect(await screen.findByText(done)).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: '홈으로' })).toHaveAttribute('href', '/')
    expect(screen.queryByRole('button', { name: '승인' })).not.toBeInTheDocument()
    const call = server.calls.find((candidate) => candidate.url.includes(path))
    expect(call?.body).toEqual({ category: 'design-mismatch', reason: '설계 3절과 달라요' })
  })

  describe('질문 있음', () => {
    const question = { text: '경계 검사를 어떻게 할지 정해 주세요.', options: ['Spring Boot 4.1로 내리기', 'ArchUnit으로 직접 만들기'] }
    const asking = () => detail({ state: '질문 있음', grade: null, question })

    it('질문과 선택지를 보이고 선택지를 고르면 답변 칸에 채우고 보내면 답변 요청을 보낸다', async () => {
      const user = userEvent.setup()
      const server = serve(asking())
      renderDetail()

      expect(await screen.findByText('경계 검사를 어떻게 할지 정해 주세요.')).toBeInTheDocument()
      expect(screen.getByRole('button', { name: '답변 보내기' })).toBeDisabled()
      await user.click(screen.getByRole('radio', { name: /ArchUnit으로 직접 만들기/ }))
      const box = screen.getByRole('textbox', { name: '답변' })
      expect(box).toHaveValue('2번으로 가요. ')
      await user.type(box, '규칙은 직접 관리해요')
      await user.click(screen.getByRole('button', { name: '답변 보내기' }))

      await waitFor(() => expect(server.calls.some((call) => call.url.includes('/answer'))).toBe(true))
      expect(server.calls.find((call) => call.url.includes('/answer'))?.body).toEqual({ text: '2번으로 가요. 규칙은 직접 관리해요' })
    })

    it('보내는 사이 업무가 다른 상태로 바뀌어도 입력하던 답변을 지우지 않는다', async () => {
      const user = userEvent.setup()
      const server = serve(asking(), {
        answer: () =>
          new Response(JSON.stringify({ type: '/problems/invalid-transition', status: 409, detail: '답변은 질문 있음에서만 할 수 있어요' }), { status: 409 }),
      })
      renderDetail()

      await user.type(await screen.findByRole('textbox', { name: '답변' }), '1번으로 갈게요')
      server.current = detail({ state: '할 일', grade: null })
      await user.click(screen.getByRole('button', { name: '답변 보내기' }))

      expect(await screen.findByRole('alert')).toHaveTextContent('이 업무는 방금 다른 상태로 바뀌었어요.')
      await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('이 업무는 이제 질문 상태가 아니에요'))
      expect(screen.getByRole('textbox', { name: '답변' })).toHaveValue('1번으로 갈게요')
      expect(screen.queryByRole('button', { name: /답변 보내기|다시 보내기/ })).not.toBeInTheDocument()
    })

    it('문서가 방금 수정돼 실패하면 답변을 남기고 다시 보내기로 바뀐다', async () => {
      const user = userEvent.setup()
      serve(asking(), {
        answer: () => new Response(JSON.stringify({ type: '/problems/conflict', status: 409, detail: '문서가 방금 수정됐어요' }), { status: 409 }),
      })
      renderDetail()

      await user.type(await screen.findByRole('textbox', { name: '답변' }), '2번으로 가요')
      await user.click(screen.getByRole('button', { name: '답변 보내기' }))

      expect(await screen.findByRole('alert')).toHaveTextContent('문서가 방금 수정됐어요')
      expect(screen.getByRole('textbox', { name: '답변' })).toHaveValue('2번으로 가요')
      expect(screen.getByRole('button', { name: '다시 보내기' })).toBeEnabled()
    })
  })

  it('없는 업무는 찾을 수 없다고 하고 보드로 돌아가는 링크를 보인다', async () => {
    serve(detail())
    renderDetail('T99')

    expect(await screen.findByRole('heading', { name: '이 업무를 찾을 수 없어요' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '보드로 돌아가기' })).toHaveAttribute('href', '/projects/ilgaemi/board')
  })
})

describe('검증 기록과 변경 파일', () => {
  const fileList = {
    projectId: 'ilgaemi',
    taskId: 'T09',
    repository: '/r',
    base: { commit: 'abc', ref: 'main' },
    tree: 'bbb',
    verifiedTree: 'aaa',
    files: [
      { path: 'server/src/test/SseStreamTest.kt', added: 12, deleted: 1, binary: false, changedAfterVerification: false },
      { path: 'server/src/main/SseHub.kt', added: 48, deleted: 0, binary: false, changedAfterVerification: true },
      { path: 'logo.png', added: null, deleted: null, binary: true, changedAfterVerification: false },
    ],
  }

  let verifyResponse: Response
  let filesResponse: () => Response

  beforeEach(() => {
    verifyResponse = new Response(null, { status: 202 })
    filesResponse = () => new Response(JSON.stringify(fileList))
  })

  function serveWithFiles(initial: TaskDetail, requests: string[]) {
    serve(initial)
    const base = vi.mocked(fetch).getMockImplementation()
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string, init?: RequestInit) => {
        requests.push(`${init?.method ?? 'GET'} ${url}`)
        if (url.startsWith('/api/tasks/T09/files/diff')) {
          return Promise.resolve(new Response(JSON.stringify({ path: 'x', text: diffText, truncated: false })))
        }
        if (url.startsWith('/api/tasks/T09/files')) {
          return Promise.resolve(filesResponse())
        }
        if (url.startsWith('/api/tasks/T09/verify')) {
          return Promise.resolve(verifyResponse)
        }
        return base?.(url, init) ?? Promise.resolve(new Response('{}'))
      }),
    )
  }

  it('검증 기록에 종류·결과·소요 시간·테스트 수 변화·트리를 보인다', async () => {
    const records = [
      { id: 'v2', kind: 'full', grade: 'verified', treeHash: '3f9a1c2d', exitCode: 0, testCount: 18, startedAt: 1_000, finishedAt: 73_000 },
      { id: 'v1', kind: 'full', grade: 'failed', treeHash: 'b70e44d1', exitCode: 1, testCount: 12, startedAt: 500, finishedAt: 800 },
    ]
    serveWithFiles(detail({ verifications: records as TaskDetail['verifications'] }), [])
    renderDetail()

    const card = await screen.findByRole('region', { name: '검증 기록' })
    expect(within(card).getByText('2회')).toBeInTheDocument()
    expect(within(card).getByText('통과')).toBeInTheDocument()
    expect(within(card).getByText('실패')).toBeInTheDocument()
    expect(within(card).getByText('1분 12초')).toBeInTheDocument()
    expect(within(card).getByText('테스트 18개 (+6)')).toBeInTheDocument()
    expect(within(card).getByText('트리 3f9a1c2')).toBeInTheDocument()
  })

  it('실패한 검증은 이유와 출력 끝부분을, Stop 관문이 막은 횟수와 함께 보인다', async () => {
    const records = [
      { id: 'v1', kind: 'fast', grade: 'insufficient', treeHash: 'x', exitCode: 0, testCount: 10, startedAt: 1, finishedAt: 2, reason: '테스트 수가 12개에서 10개로 줄어듦', outputTail: '테스트 수가 12개에서 10개로 줄어듦\n\u001b[31mFAILED\u001b[0m 17 tests' },
    ]
    serveWithFiles({ ...detail({ verifications: records as TaskDetail['verifications'] }), stopBlocks: 2 }, [])
    renderDetail()

    const card = await screen.findByRole('region', { name: '검증 기록' })
    expect(within(card).getByText('Stop 관문이 퇴근을 막았어요 (2회). 개미가 이어서 고쳤는지 확인해 주세요.')).toBeInTheDocument()
    expect(within(card).getByText('테스트 수가 12개에서 10개로 줄어듦')).toBeInTheDocument()
    expect(within(card).getByLabelText('검증 출력 끝부분')).toHaveTextContent('FAILED 17 tests')
  })

  it('전체 검사는 통과했지만 검토가 없어 판정 대기로 못 간 이유를 검증 기록에 보여 준다', async () => {
    const hold = '전체 검사는 통과했지만 마지막 코드 변경 뒤 검토가 없어서 리뷰 대기로 옮기지 않았어요. 개미가 검토를 받고 다시 퇴근을 선언하면 옮겨져요.'
    serveWithFiles({ ...detail(), reviewHold: hold }, [])
    renderDetail()

    const card = await screen.findByRole('region', { name: '검증 기록' })
    expect(within(card).getByText(hold)).toBeInTheDocument()
  })

  it('빠른 검증은 기록에 남기되 등급에 안 들어간다고 말하고, 등급을 정한 전체 검증을 짚어 준다', async () => {
    const records = [
      { id: 'v2', kind: 'fast', grade: 'verified', treeHash: '3f9a1c2d', exitCode: 0, testCount: 3, startedAt: 9_000, finishedAt: 10_000 },
      { id: 'v1', kind: 'full', grade: 'insufficient', treeHash: '3f9a1c2d', exitCode: 0, testCount: 5, startedAt: 1_000, finishedAt: 2_000 },
    ]
    serveWithFiles(detail({ grade: 'insufficient', verifications: records as TaskDetail['verifications'] }), [])
    renderDetail()

    const card = await screen.findByRole('region', { name: '검증 기록' })
    const [fast, full] = within(card).getAllByRole('listitem')
    expect(fast).toHaveTextContent('퇴근 확인용 · 등급에 안 들어가요')
    expect(fast).not.toHaveTextContent('등급 기준')
    expect(full).toHaveTextContent('등급 기준')
    expect(within(screen.getByRole('article', { name: '업무 문서' })).getByText('근거 부족 · 테스트 5개')).toBeInTheDocument()
  })

  it('빠른 검증이 도는 중에는 승인을 막지 않는다', async () => {
    const records = [
      { id: 'v2', kind: 'fast', grade: 'none', treeHash: '3f9a1c2d', exitCode: null, testCount: null, startedAt: 9_000, finishedAt: null },
      { id: 'v1', kind: 'full', grade: 'verified', treeHash: '3f9a1c2d', exitCode: 0, testCount: 18, startedAt: 1_000, finishedAt: 2_000 },
    ]
    serveWithFiles(detail({ verifications: records as TaskDetail['verifications'] }), [])
    renderDetail()

    expect(await screen.findByRole('button', { name: '승인' })).toBeEnabled()
    expect(screen.getByText('검사 통과 · 테스트 18개')).toBeInTheDocument()
  })

  it('검증한 기록이 없으면 빈 화면 문장을 보인다', async () => {
    serveWithFiles(detail({ verifications: [] }), [])
    renderDetail()

    const card = await screen.findByRole('region', { name: '검증 기록' })
    expect(within(card).getByText('아직 검증하지 않았어요')).toBeInTheDocument()
    expect(within(card).getByText('개미가 퇴근하거나 Stop 관문이 돌면 결과가 남아요.')).toBeInTheDocument()
  })

  it('변경 파일 합계와 검증 뒤 바뀜 표시를 보이고 diff는 펼칠 때만 읽는다', async () => {
    const user = userEvent.setup()
    const requests: string[] = []
    serveWithFiles(detail({ grade: 'verified', same: false, approval: { blockedReason: '검증한 뒤 파일이 바뀌었어요.' } }), requests)
    renderDetail()

    const card = await screen.findByRole('region', { name: '변경 파일' })
    expect(await within(card).findByText('+60')).toBeInTheDocument()
    expect(within(card).getByText(/파일 3개/)).toBeInTheDocument()
    expect(within(card).getByText('검증 뒤 바뀜')).toBeInTheDocument()
    expect(await screen.findByText('검증한 뒤 파일이 바뀌었어요.')).toBeInTheDocument()

    const before = requests.filter((request) => request.includes('/files/diff?path=server%2Fsrc%2Fmain%2FSseHub.kt')).length
    expect(before).toBe(0)
    await user.click(within(card).getByRole('button', { name: /SseHub\.kt/ }))
    expect(await within(card).findByRole('group', { name: /SseHub\.kt 변경 내용/ })).toBeInTheDocument()
    expect(requests.some((request) => request.includes('/files/diff?path=server%2Fsrc%2Fmain%2FSseHub.kt'))).toBe(true)
  })

  it('되돌린 트리라서 막혔으면 서버가 준 할 일을 그대로 보인다', async () => {
    const reason = '예전에 통과한 상태로 되돌려서 다시 검증해도 새 기록이 남지 않아요. 반려하거나 파일을 바꾼 뒤 다시 검증해 주세요.'
    serveWithFiles(detail({ grade: 'verified', same: false, approval: { blockedReason: reason } }), [])
    renderDetail()

    const card = await screen.findByRole('region', { name: '변경 파일' })
    expect(await within(card).findByText('검증 뒤 바뀜')).toBeInTheDocument()
    expect(await screen.findByText(reason)).toBeInTheDocument()
  })

  it('변경 파일을 볼 작업 폴더가 없으면 파일 목록 대신 서버가 준 이유를 보인다', async () => {
    const reason = '이 업무의 변경 파일을 볼 작업 폴더를 찾지 못했어요.'
    filesResponse = () =>
      new Response(JSON.stringify({ type: '/problems/verification-folder-not-found', detail: reason }), {
        status: 409,
        headers: { 'Content-Type': 'application/problem+json' },
      })
    serveWithFiles(detail(), [])
    renderDetail()

    const card = await screen.findByRole('region', { name: '변경 파일' })
    expect(await within(card).findByRole('alert')).toHaveTextContent(reason)
    expect(within(card).queryByRole('listitem')).not.toBeInTheDocument()
    expect(within(card).queryByText('변경된 파일이 없어요.')).not.toBeInTheDocument()
  })

  it('완료 업무의 작업 폴더가 없으면 착수 안내 대신 더 보여 주지 않는다고만 말한다', async () => {
    const reason = '`ilgaemi/T09` 브랜치의 worktree를 만들어 주세요'
    filesResponse = () =>
      new Response(JSON.stringify({ type: '/problems/verification-folder-not-found', detail: reason }), {
        status: 409,
        headers: { 'Content-Type': 'application/problem+json' },
      })
    serveWithFiles(detail({ state: '완료' }), [])
    renderDetail()

    const card = await screen.findByRole('region', { name: '변경 파일' })
    expect(await within(card).findByText('완료한 업무의 작업 폴더가 없어서 변경 파일은 더 보여 주지 않아요.')).toBeInTheDocument()
    expect(within(card).queryByRole('alert')).not.toBeInTheDocument()
    expect(within(card).queryByText(reason)).not.toBeInTheDocument()
  })

  it('diff에 건너뛰기 표식이 추가됐으면 경고하고 그 줄 보기로 파일을 펼친다', async () => {
    const user = userEvent.setup()
    serveWithFiles(detail(), [])
    renderDetail()

    const alertRow = await screen.findByText(/건너뛰기 표식이 추가됐어요/)
    expect(alertRow).toHaveTextContent('SseStreamTest.kt 41번 줄')
    await user.click(screen.getByRole('button', { name: '그 줄 보기' }))

    const card = screen.getByRole('region', { name: '변경 파일' })
    expect(await within(card).findByText('건너뛰기 추가됨')).toBeInTheDocument()
    expect(within(card).getAllByText('건너뛰기 추가')[0]).toBeInTheDocument()
  })

  it('승인할 수 없을 때 다시 검증을 누르면 검증을 시작하고 버튼이 잠긴다', async () => {
    const user = userEvent.setup()
    const requests: string[] = []
    serveWithFiles(detail({ grade: 'insufficient', approval: { blockedReason: '근거 부족이라 승인할 수 없어요.' } }), requests)
    renderDetail()

    await user.click(await screen.findByRole('button', { name: '다시 검사' }))

    expect(await screen.findByRole('button', { name: '검사 시작함' })).toBeDisabled()
    expect(requests).toContain('POST /api/tasks/T09/verify?project=ilgaemi')
    expect(screen.getByText('전체 검사를 시작했어요. 끝나면 이 화면이 바뀌어요.')).toBeInTheDocument()
  })

  it('검증할 작업 폴더가 없어 거절되면 서버가 준 이유를 보이고 버튼은 다시 누를 수 있다', async () => {
    const user = userEvent.setup()
    const reason = '이 업무를 검증할 작업 폴더를 찾지 못했어요. `ilgaemi start T09`로 띄운 세션이나 `ilgaemi/T09` worktree가 필요해요'
    verifyResponse = new Response(
      JSON.stringify({ type: '/problems/verification-folder-not-found', title: 'Conflict', status: 409, detail: reason }),
      { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
    )
    serveWithFiles(detail({ grade: 'none', verifications: [], approval: { blockedReason: '아직 검증하지 않았어요. 검증해야 승인할 수 있어요.' } }), [])
    renderDetail()

    await user.click(await screen.findByRole('button', { name: '다시 검사' }))

    expect(await screen.findByRole('alert')).toHaveTextContent(reason)
    expect(screen.getByRole('button', { name: '다시 검사' })).toBeEnabled()
    expect(screen.queryByText('전체 검사를 시작했어요. 끝나면 이 화면이 바뀌어요.')).not.toBeInTheDocument()
  })

  it('검증이 도는 중이면 승인 영역과 검증 기록이 모두 검증 중이라고 하고 다시 검증을 막는다', async () => {
    const records = [
      { id: 'v2', kind: 'full', grade: 'none', treeHash: '3f9a1c2d', exitCode: null, testCount: null, startedAt: 9_000, finishedAt: null },
      { id: 'v1', kind: 'full', grade: 'insufficient', treeHash: '3f9a1c2d', exitCode: 0, testCount: 17, startedAt: 1_000, finishedAt: 2_000 },
    ]
    serveWithFiles(detail({ grade: 'insufficient', verifications: records as TaskDetail['verifications'], approval: { blockedReason: '검증 중이에요. 끝나면 승인할 수 있는지 알려 드려요.' } }), [])
    renderDetail()

    const card = await screen.findByRole('region', { name: '검증 기록' })
    expect(within(card).getByText('검증 중')).toBeInTheDocument()
    expect(await screen.findByRole('button', { name: '검사 중' })).toBeDisabled()
    expect(screen.getByText('검증 중이에요. 끝나면 승인할 수 있는지 알려 드려요.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '승인' })).toBeDisabled()
    expect(screen.queryByText('검사 전')).not.toBeInTheDocument()
  })

  it('승인할 수 있을 때는 다시 검사 버튼을 보이지 않는다', async () => {
    serveWithFiles(detail(), [])
    renderDetail()

    await screen.findByRole('button', { name: '승인' })
    expect(screen.queryByRole('button', { name: '다시 검사' })).not.toBeInTheDocument()
  })
})
