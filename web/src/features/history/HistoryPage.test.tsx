import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider, useLocation } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import { HistoryPage } from './HistoryPage'
import type { HistoryItem } from './history'

const today = new Date()
today.setHours(9, 30, 0, 0)

function entry(overrides: Partial<HistoryItem>): HistoryItem {
  return {
    id: 1,
    at: today.getTime(),
    actor: 'director',
    role: null,
    taskId: 'T08',
    taskTitle: '실제 훅 입력 고정 파일 수집',
    from: '리뷰 대기',
    to: '완료',
    kind: 'approved',
    lines: [{ label: '승인', text: '검증한 트리 그대로 승인했어요' }],
    commit: null,
    grade: 'verified',
    gradeReason: null,
    ...overrides,
  }
}

const review = entry({
  id: 2,
  actor: 'session',
  role: '백엔드',
  taskId: 'T09',
  taskTitle: '/hooks/{event} 수신',
  from: '진행 중',
  to: '리뷰 대기',
  kind: 'review',
  lines: [
    { label: '해결', text: 'events와 sessions를 한 트랜잭션으로 묶어 저장' },
    { label: '확인', text: '테스트 12 → 18' },
  ],
  commit: 'a1b2c3d',
})

const all = { all: 2, director: 1, failed: 0, approved: 1 }

function serve(respond: (url: string) => Response | Promise<Response>) {
  const urls: string[] = []
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) => {
      urls.push(url)
      return Promise.resolve(respond(url))
    }),
  )
  return urls
}

function Probe() {
  const location = useLocation()
  return <p data-testid="where">{`${location.pathname}${location.search}|${JSON.stringify(location.state)}`}</p>
}

function renderHistory(initial = '/projects/ilgaemi/history') {
  const router = createMemoryRouter(
    [
      { path: '/projects/:projectId/history', element: <HistoryPage /> },
      { path: '/projects/:projectId/board', element: <p>보드 화면</p> },
      { path: '/projects/:projectId/tasks/:taskId', element: <Probe /> },
    ],
    { initialEntries: [initial] },
  )
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return router
}

describe('업무 기록 화면', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('날짜별 묶음에 건수와 줄마다 누가·상태 변화·요약·검증 등급을 보인다', async () => {
    serve(() => new Response(JSON.stringify({ projectId: 'ilgaemi', counts: all, items: [entry({}), review] })))
    renderHistory()

    const group = await screen.findByRole('region', { name: /^오늘 · / })
    expect(within(group).getByText('2건')).toBeInTheDocument()
    expect(screen.getByText('최근 7일 기록 2건, 승인 1건.')).toBeInTheDocument()

    const approved = within(group).getByRole('link', { name: /T08/ }).closest('li') as HTMLElement
    expect(within(approved).getByText('디렉터')).toBeInTheDocument()
    expect(within(approved).getByText('판정 대기')).toBeInTheDocument()
    expect(within(approved).getByText('끝')).toBeInTheDocument()
    expect(within(approved).getByText('검증한 트리 그대로 승인했어요')).toBeInTheDocument()
    expect(within(approved).getByText('검사 통과')).toBeInTheDocument()
    expect(within(approved).getByText('오전 9:30')).toBeInTheDocument()

    const submitted = within(group).getByRole('link', { name: /T09/ }).closest('li') as HTMLElement
    expect(within(submitted).getByText('백엔드 개미')).toBeInTheDocument()
    expect(within(submitted).getByText('events와 sessions를 한 트랜잭션으로 묶어 저장')).toBeInTheDocument()
    expect(within(submitted).getByText(/a1b2c3d/)).toBeInTheDocument()
    expect(within(submitted).getByText('테스트 12 → 18')).toBeInTheDocument()
  })

  it('필터 4개와 개수를 보이고, 고르면 그 필터로 다시 읽고 주소에 남긴다', async () => {
    const urls = serve(() => new Response(JSON.stringify({ projectId: 'ilgaemi', counts: { all: 9, director: 4, failed: 2, approved: 4 }, items: [entry({})] })))
    const user = userEvent.setup()
    const router = renderHistory()

    const filters = await screen.findByRole('group', { name: '기록 거르기' })
    await screen.findByRole('link', { name: /T08/ })
    expect(within(filters).getAllByRole('button').map((button) => button.textContent)).toEqual(['전체', '디렉터가 볼 것4', '실패·근거 부족2', '승인4'])
    expect(within(filters).getByRole('button', { name: '전체' })).toHaveAttribute('aria-pressed', 'true')

    await user.click(within(filters).getByRole('button', { name: /^승인/ }))
    await waitFor(() => expect(urls.some((url) => url.includes('filter=approved'))).toBe(true))
    expect(router.state.location.search).toBe('?filter=approved')
    expect(within(filters).getByRole('button', { name: /^승인/ })).toHaveAttribute('aria-pressed', 'true')
  })

  it('줄을 누르면 업무 상세로 가고, 돌아갈 곳은 필터까지 포함한 기록이다', async () => {
    serve(() => new Response(JSON.stringify({ projectId: 'ilgaemi', counts: all, items: [entry({})] })))
    const user = userEvent.setup()
    renderHistory('/projects/ilgaemi/history?filter=approved')

    await user.click(await screen.findByRole('link', { name: /T08/ }))

    expect(await screen.findByTestId('where')).toHaveTextContent(
      '/projects/ilgaemi/tasks/T08|{"origin":{"label":"기록","to":"/projects/ilgaemi/history?filter=approved"}}',
    )
  })

  it('근거 부족이면 등급 아래에 이유를 보인다', async () => {
    serve(
      () =>
        new Response(
          JSON.stringify({
            projectId: 'ilgaemi',
            counts: all,
            items: [review, entry({ id: 3, taskId: 'T11', taskTitle: 'SSE', to: '리뷰 대기', from: '진행 중', kind: 'review', grade: 'insufficient', gradeReason: '건너뛴 테스트가 1개 늘었어요', lines: [] })],
          }),
        ),
    )
    renderHistory()

    expect(await screen.findByText('근거 부족')).toBeInTheDocument()
    expect(screen.getByText('건너뛴 테스트가 1개 늘었어요')).toBeInTheDocument()
  })

  it('기록이 하나도 없으면 다음에 일어날 일을 알려 준다', async () => {
    serve(() => new Response(JSON.stringify({ projectId: 'ilgaemi', counts: { all: 0, director: 0, failed: 0, approved: 0 }, items: [] })))
    renderHistory()

    expect(await screen.findByText('최근 7일 동안 기록이 없어요')).toBeInTheDocument()
    expect(screen.getByText('개미가 퇴근하거나 디렉터가 승인하면 여기 보여요.')).toBeInTheDocument()
  })

  it('필터에 맞는 기록이 없으면 전체 보기로 돌아가는 버튼을 준다', async () => {
    serve((url) =>
      url.includes('filter=failed')
        ? new Response(JSON.stringify({ projectId: 'ilgaemi', counts: all, items: [] }))
        : new Response(JSON.stringify({ projectId: 'ilgaemi', counts: all, items: [entry({})] })),
    )
    const user = userEvent.setup()
    const router = renderHistory('/projects/ilgaemi/history?filter=failed')

    expect(await screen.findByText('이 조건에 맞는 기록이 없어요')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '전체 보기' }))

    expect(await screen.findByRole('link', { name: /T08/ })).toBeInTheDocument()
    expect(router.state.location.search).toBe('')
  })

  it('불러오지 못하면 이유와 다시 불러오기 버튼을 보이고 누르면 다시 읽는다', async () => {
    let healthy = false
    const urls = serve(() =>
      healthy
        ? new Response(JSON.stringify({ projectId: 'ilgaemi', counts: all, items: [entry({})] }))
        : new Response(JSON.stringify({ status: 500, detail: '서버 오류' }), { status: 500 }),
    )
    const user = userEvent.setup()
    renderHistory()

    expect(await screen.findByRole('alert', undefined, { timeout: 5000 })).toHaveTextContent('기록을 불러오지 못했어요')
    const before = urls.length
    healthy = true
    await user.click(screen.getByRole('button', { name: '다시 불러오기' }))

    expect(await screen.findByRole('link', { name: /T08/ })).toBeInTheDocument()
    expect(urls.length).toBeGreaterThan(before)
  })

  it('머리의 전환에서 기록이 선택돼 있고 보드로 갈 수 있다', async () => {
    serve(() => new Response(JSON.stringify({ projectId: 'ilgaemi', counts: all, items: [entry({})] })))
    const user = userEvent.setup()
    renderHistory()

    const toggle = await screen.findByRole('group', { name: '보기 전환' })
    expect(within(toggle).getByText('기록')).toHaveAttribute('aria-current', 'page')
    await user.click(within(toggle).getByRole('link', { name: '보드' }))
    expect(await screen.findByText('보드 화면')).toBeInTheDocument()
  })
})
