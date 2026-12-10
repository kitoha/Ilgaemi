import { QueryClientProvider } from '@tanstack/react-query'
import userEvent from '@testing-library/user-event'
import { render, screen, within } from '@testing-library/react'
import { createQueryClient } from '../../api/queryClient'
import { session } from '../../test/sessions'
import { OfficePage } from './OfficePage'

vi.mock('./atlas', () => ({ loadOfficeAssets: () => new Promise(() => {}) }))

function renderPage(projects: unknown[], sessions: unknown[] = [], inboxItems: unknown[] = []) {
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) => {
      if (url.startsWith('/api/sessions')) {
        return Promise.resolve(new Response(JSON.stringify({ sessions })))
      }
      if (url.startsWith('/api/inbox')) {
        return Promise.resolve(new Response(JSON.stringify({ items: inboxItems, counts: {}, projectErrors: [], attention: [] })))
      }
      return Promise.resolve(new Response(JSON.stringify(projects)))
    }),
  )
  render(
    <QueryClientProvider client={createQueryClient()}>
      <OfficePage />
    </QueryClientProvider>,
  )
}

describe('라이브 오피스 화면', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('방 네 개를 그림 하나로 설명하고 방 이름표를 보인다', async () => {
    renderPage([{ id: 'ilgaemi', total: 10, counts: { 완료: 4 } }])

    expect(screen.getByRole('img', { name: /방 네 개/ })).toBeInTheDocument()
    expect(await screen.findByText('01 ilgaemi')).toBeInTheDocument()
    expect(screen.getByText('02 업무 공간 2')).toBeInTheDocument()
    expect(screen.getByText('03 회의실')).toBeInTheDocument()
    expect(screen.getByText('04 휴게실')).toBeInTheDocument()
  })

  it('방 아래에 프로젝트 카드를 진행률과 함께 보인다', async () => {
    renderPage([{ id: 'ilgaemi', total: 10, counts: { 완료: 4 } }])

    const cards = within(await screen.findByRole('list', { name: '프로젝트' }))
    expect(await cards.findByText('ilgaemi')).toBeInTheDocument()
    expect(cards.getByText('진행률 40% · 10개 중 4개 끝')).toBeInTheDocument()
  })

  it('프로젝트가 없으면 다음에 할 일을 알려 준다', async () => {
    renderPage([])

    expect(await screen.findByText(/등록된 프로젝트가 없어요/)).toBeInTheDocument()
  })

  const working = session({
    id: 's1',
    taskId: 'T09',
    taskTitle: 'hooks 수신',
    lastTool: { tool: 'Read', target: '/repo/README.md', at: new Date().toISOString() },
  })

  it('일하는 세션의 말풍선에 마지막 도구와 업무를 보이고 카드에 일하는 수를 보인다', async () => {
    renderPage([{ id: 'ilgaemi', total: 10, counts: {} }], [working])

    const bubbles = within(await screen.findByRole('list', { name: '개미 상태' }))
    expect(await bubbles.findByText('Read · README.md')).toBeInTheDocument()
    expect(bubbles.getByText('백엔드 개미 · T09 hooks 수신')).toBeInTheDocument()
    expect(await screen.findByText('1마리 일하는 중')).toBeInTheDocument()
  })

  it('업무에 연결되지 않은 세션은 말풍선도 일하는 수도 없다', async () => {
    const director = session({ id: 'director', taskId: null, taskTitle: null, role: null, lastTool: { tool: 'Bash', target: 'ls', at: new Date().toISOString() } })
    renderPage([{ id: 'ilgaemi', total: 10, counts: {} }], [working, director])

    const bubbles = within(await screen.findByRole('list', { name: '개미 상태' }))
    expect(await bubbles.findByText('Read · README.md')).toBeInTheDocument()
    expect(bubbles.queryByText('Bash · ls')).not.toBeInTheDocument()
    expect(await screen.findByText('1마리 일하는 중')).toBeInTheDocument()
  })

  it('말풍선 앞의 점이 일하는 중과 내 차례를 구분한다', async () => {
    const waiting = session({ id: 's2', taskId: 'T10', taskTitle: '업무 상세', startedAt: new Date(Date.now() - 30 * 60_000).toISOString(), turn: 'waiting' })
    renderPage([{ id: 'ilgaemi', total: 10, counts: {} }], [working, waiting])

    const bubbles = within(await screen.findByRole('list', { name: '개미 상태' }))
    expect(await bubbles.findByRole('img', { name: '일하는 중' })).toBeInTheDocument()
    expect(bubbles.getByRole('img', { name: '내 차례' })).toBeInTheDocument()
    expect(bubbles.getByText('내 차례 · 입력을 기다려요')).toBeInTheDocument()
  })

  it('.md 문서를 고치는 세션의 말풍선에 문서 아이콘과 기록 중을 보인다', async () => {
    const recording = { ...working, lastTool: { tool: 'Write', target: '/repo/vault/T63.md', at: new Date().toISOString() } }
    renderPage([{ id: 'ilgaemi', total: 10, counts: {} }], [recording])

    const bubbles = within(await screen.findByRole('list', { name: '개미 상태' }))
    expect(await bubbles.findByText('기록 중 · T63.md')).toBeInTheDocument()
    expect(bubbles.getByRole('img', { name: '문서에 기록 중' })).toBeInTheDocument()
  })

  it('다른 도구를 쓰는 세션에는 문서 아이콘이 없다', async () => {
    renderPage([{ id: 'ilgaemi', total: 10, counts: {} }], [working])

    const bubbles = within(await screen.findByRole('list', { name: '개미 상태' }))
    expect(await bubbles.findByText('Read · README.md')).toBeInTheDocument()
    expect(bubbles.queryByRole('img', { name: '문서에 기록 중' })).not.toBeInTheDocument()
  })

  it('디렉터를 기다리는 업무의 세션에만 느낌표가 붙는다', async () => {
    renderPage([{ id: 'ilgaemi', total: 10, counts: {} }], [working], [{ projectId: 'ilgaemi', id: 'T09', state: '리뷰 대기', title: 't', docPath: 'd', deps: [] }])

    expect(await screen.findByRole('img', { name: '디렉터를 기다려요' })).toBeInTheDocument()
  })

  it('일시정지 버튼은 눌린 상태를 바꾸고 다시 누르면 풀린다', async () => {
    const user = userEvent.setup()
    renderPage([{ id: 'ilgaemi', total: 10, counts: {} }], [working])

    await user.click(await screen.findByRole('button', { name: '일시정지' }))
    expect(screen.getByRole('button', { name: '다시 움직이기' })).toHaveAttribute('aria-pressed', 'true')
    await user.click(screen.getByRole('button', { name: '다시 움직이기' }))
    expect(screen.getByRole('button', { name: '일시정지' })).toHaveAttribute('aria-pressed', 'false')
  })
})
