import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import type { TaskDetail } from '../board/columns'
import reviewBody from '../../../e2e/scenarios/documents/hook-receipt-review.md?raw'
import { TaskDetailPage } from './TaskDetailPage'
import { taskDetail, type TaskDetailOverrides } from '../../test/taskDetail'

function detail(overrides: { state?: string; grade?: string | null; same?: boolean; body?: string; question?: TaskDetail['question']; approval?: TaskDetail['task']['approval'] } = {}): TaskDetail {
  const { state = '리뷰 대기', grade = 'verified', same = true, body = reviewBody, question = null, approval } = overrides
  return taskDetail({
    state,
    grade,
    task: { deps: [{ id: 'T07', title: '부트', state: '완료' }], waitingSince: Date.now() - 3 * 3_600_000, ...(approval === undefined ? {} : { approval }) },
    body,
    question,
    waitingTasks: [{ id: 'T10', title: null, state: null }],
    transitions: [{ from: '할 일', to: '진행 중', actor: 'ant', reason: null, at: 1_000 }],
    verifications: [{ id: 'v1', kind: 'full', grade: 'verified', treeHash: '3f9a1c2d', exitCode: 0, testCount: 18, startedAt: 2_000, finishedAt: 3_000 }],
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
      if (url.startsWith('/api/sessions')) {
        return Promise.resolve(
          new Response(JSON.stringify({ sessions: [{ id: '7f3a2c9999', projectId: 'ilgaemi', state: 'ended', taskId: 'T09', branch: 'ilgaemi/T09', startedAt: '2026-12-01T00:00:00Z' }] })),
        )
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
    expect(screen.getByText('리뷰 대기')).toBeInTheDocument()
    expect(screen.getByText('검증됨')).toBeInTheDocument()
    expect(screen.getByText('M1 관찰 · 크기 M')).toBeInTheDocument()
    expect(screen.getByText('vault/업무/T09-훅-수신.md')).toBeInTheDocument()
  })

  it('문제·해결·확인·다음·완료 기준을 보이고 확인은 개미가 적음과 기계가 확인으로 나눈다', async () => {
    serve(detail())
    renderDetail()

    await screen.findByRole('heading', { name: '문제' })
    expect(screen.getByText('Claude Code 세션이 무엇을 하는지 기록할 입구가 없다.')).toBeInTheDocument()
    expect(screen.getByLabelText('커밋 a1b2c3d')).toBeInTheDocument()
    expect(screen.getByText('개미가 적음').nextElementSibling).toHaveTextContent('확인 고정 파일 6개 재생 계약 테스트 통과')
    expect(screen.getByText('기계가 확인').nextElementSibling).toHaveTextContent('검증됨 · 테스트 18개')
    expect(screen.getByRole('heading', { name: '다음' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: '완료 기준' }).parentElement).toHaveTextContent('2 / 3')
  })

  it('오른쪽에 담당·선행 업무·브랜치·세션·기다리는 업무·기다린 시간과 진행 기록을 보인다', async () => {
    serve(detail())
    renderDetail()

    const info = await screen.findByRole('region', { name: '업무 정보' })
    expect(within(info).getByText('백엔드 개미')).toBeInTheDocument()
    expect(within(info).getByRole('link', { name: /T07 완료/ })).toHaveAttribute('href', '/projects/ilgaemi/tasks/T07')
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

    expect(await screen.findByText(/검증한 트리와 지금 트리가 같아요 · 3f9a1c2/)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '승인' }))

    await waitFor(() => expect(server.calls.some((call) => call.url.includes('/approve'))).toBe(true))
  })

  it('검증 뒤 파일이 바뀌었으면 승인 버튼을 끄고 이유를 보인다', async () => {
    serve(detail({ same: false, approval: { blockedReason: '검증한 뒤 파일이 바뀌었어요. 다시 검증해야 승인할 수 있어요.' } }))
    renderDetail()

    expect(await screen.findByRole('button', { name: '승인' })).toBeDisabled()
    expect(screen.getByRole('status')).toHaveTextContent('검증한 뒤 파일이 바뀌었어요')
    expect(screen.getByRole('button', { name: '반려' })).toBeEnabled()
  })

  it('테스트 수가 줄어든 업무는 새 기준을 알리고 승인할 수 있다', async () => {
    serve(detail({ grade: 'insufficient', approval: { blockedReason: null, newTestBaseline: 3 } }))
    renderDetail()

    expect(await screen.findByText('승인하면 테스트 3개가 새 기준이 돼요')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '승인' })).toBeEnabled()
    expect(screen.queryByText(/검증한 트리와 지금 트리가 같아요/)).not.toBeInTheDocument()
  })

  it('근거 부족 등급이면 승인 버튼을 끈다', async () => {
    serve(detail({ grade: 'insufficient', approval: { blockedReason: '근거 부족이라 승인할 수 없어요.' } }))
    renderDetail()

    expect(await screen.findByRole('button', { name: '승인' })).toBeDisabled()
    expect(screen.getByText('근거 부족')).toBeInTheDocument()
  })

  it('리뷰 대기가 아니면 반려·승인 버튼이 없다', async () => {
    serve(detail({ state: '진행 중', grade: null }))
    renderDetail()

    await screen.findByRole('heading', { level: 1 })
    expect(screen.queryByRole('button', { name: '승인' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '반려' })).not.toBeInTheDocument()
  })

  it('반려 대화상자는 사유가 있어야 보낼 수 있고 분류 칩과 사유를 함께 보낸다', async () => {
    const user = userEvent.setup()
    const server = serve(detail())
    renderDetail()

    await user.click(await screen.findByRole('button', { name: '반려' }))
    const dialog = screen.getByRole('dialog')
    expect(within(dialog).getByRole('button', { name: '반려' })).toBeDisabled()
    await user.click(within(dialog).getByRole('button', { name: '설계와 다름' }))
    await user.type(within(dialog).getByRole('textbox', { name: '반려 사유' }), '설계 3절과 달라요')
    await user.click(within(dialog).getByRole('button', { name: '반려' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    const call = server.calls.find((candidate) => candidate.url.includes('/reject'))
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
