import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import { HomePage } from './HomePage'
import { oldestFirst, type InboxTask } from './inbox'

const hour = 3_600_000

function task(overrides: Partial<InboxTask>): InboxTask {
  return { id: 'T12', projectId: 'ilgaemi', title: '제목', state: '질문 있음', docPath: 'x.md', deps: [], ...overrides }
}

function respond(routes: Record<string, unknown>) {
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) => Promise.resolve(new Response(JSON.stringify(routes[url] ?? {}), { status: 200 }))),
  )
}

function renderHome() {
  render(
    <QueryClientProvider client={createQueryClient()}>
      <MemoryRouter>
        <HomePage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

const project = { id: 'ilgaemi', total: 47, counts: { 완료: 3, '질문 있음': 1, 막힘: 1, '리뷰 대기': 2, '진행 중': 2 }, nextTodo: { id: 'T05', title: 'GitHub Actions CI' } }

describe('홈 화면', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('질문·막힘·리뷰를 오래 기다린 순으로 이유와 기다린 시간, 행동과 함께 보여 준다', async () => {
    const now = Date.now()
    respond({
      '/api/inbox': {
        counts: {},
        projectErrors: [],
        items: [
          task({ id: 'T09', title: 'hooks', state: '리뷰 대기', grade: 'verified', summary: '검증한 그대로예요.', waitingSince: now - 2 * hour }),
          task({ id: 'T12', title: 'Modulith', state: '질문 있음', summary: '버전을 정해 주세요.', waitingSince: now - 23 * hour }),
          task({ id: 'T11', title: 'SSE', state: '리뷰 대기', grade: 'insufficient', summary: '테스트가 1개 늘었어요.', waitingSince: now - 5 * hour }),
        ],
      },
      '/api/projects': [project],
      '/api/sessions': { sessions: [] },
    })
    renderHome()

    const list = await within(screen.getByRole('region', { name: '오늘 볼 것' })).findByRole('list')
    const rows = within(list).getAllByRole('listitem')
    expect(rows.map((row) => row.textContent)).toEqual([
      expect.stringContaining('T12'),
      expect.stringContaining('T11'),
      expect.stringContaining('T09'),
    ])
    expect(rows[0]).toHaveTextContent('질문 있음')
    expect(rows[0]).toHaveTextContent('버전을 정해 주세요.')
    expect(rows[0]).toHaveTextContent('23시간 기다림')
    expect(within(rows[0]!).getByRole('link', { name: /답변/ })).toHaveAttribute('href', '/projects/ilgaemi/tasks/T12')
    expect(rows[1]).toHaveTextContent('근거 부족')
    expect(within(rows[1]!).getByRole('link', { name: /보기/ })).toBeInTheDocument()
    expect(rows[2]).toHaveTextContent('검증됨')
    expect(screen.getByText('디렉터가 확인할 업무 3건. 지금 일하는 개미는 없어요.')).toBeInTheDocument()
  })

  it('일하는 개미의 업무와 마지막 도구 활동을 보이고 세션 모두 보기로 이어진다', async () => {
    respond({
      '/api/inbox': { counts: {}, projectErrors: [], items: [] },
      '/api/projects': [],
      '/api/sessions': {
        sessions: [
          {
            id: 's1', projectId: 'ilgaemi', state: 'active', taskId: 'T31', taskTitle: 'ProcessRunner', role: '백엔드', branch: 'b',
            startedAt: new Date().toISOString(), lastEventAt: new Date().toISOString(), endedAt: null, elapsedMillis: 1000,
            lastTool: { tool: 'Edit', target: 'ProcessRunner.kt', at: new Date().toISOString() }, filesEditedWithoutTask: 0,
          },
        ],
      },
    })
    renderHome()

    const working = await screen.findByRole('region', { name: '지금 일하는 개미' })
    expect(await within(working).findByText('백엔드 개미')).toBeInTheDocument()
    expect(working).toHaveTextContent('T31')
    expect(working).toHaveTextContent('Edit · ProcessRunner.kt · 방금')
    expect(within(working).getByRole('link', { name: '세션 모두 보기' })).toHaveAttribute('href', '/sessions')
  })

  it('프로젝트 카드에 완료 수, 상태별 개수, 다음 할 일을 보인다', async () => {
    respond({ '/api/inbox': { counts: {}, projectErrors: [], items: [] }, '/api/projects': [project], '/api/sessions': { sessions: [] } })
    renderHome()

    const card = await screen.findByRole('region', { name: '프로젝트' })
    expect(await within(card).findByText('47개 중 3개 완료')).toBeInTheDocument()
    expect(card).toHaveTextContent('질문 1 · 막힘 1 · 리뷰 대기 2 · 진행 중 2')
    expect(card).toHaveTextContent('다음 할 일 · T05 GitHub Actions CI')
    expect(within(card).getByRole('progressbar')).toHaveAttribute('aria-valuenow', '6')
  })

  it('볼 것이 없으면 빈 화면 문구를 보여 준다', async () => {
    respond({ '/api/inbox': { counts: {}, projectErrors: [], items: [] }, '/api/projects': [], '/api/sessions': { sessions: [] } })
    renderHome()

    expect(await screen.findByText('오늘 볼 것이 없어요')).toBeInTheDocument()
    expect(screen.getByText('질문이나 리뷰 요청이 오면 여기 보여요.')).toBeInTheDocument()
  })

  it('데몬에 연결하지 못하면 안내를 보여 준다', async () => {
    vi.stubGlobal('fetch', vi.fn(() => Promise.reject(new TypeError('down'))))
    renderHome()

    expect(await screen.findByRole('alert', {}, { timeout: 6000 })).toHaveTextContent('일개미 데몬에 연결할 수 없어요')
  }, 10_000)
})

describe('기다린 순 정렬', () => {
  it('기다린 시간이 모르는 업무를 맨 앞에 둔다', () => {
    const sorted = oldestFirst([task({ id: 'B', waitingSince: 200 }), task({ id: 'C', waitingSince: 100 }), task({ id: 'A', waitingSince: null })])
    expect(sorted.map((item) => item.id)).toEqual(['A', 'C', 'B'])
  })
})
