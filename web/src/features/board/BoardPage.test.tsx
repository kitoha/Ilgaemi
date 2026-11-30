import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import { BoardPage } from './BoardPage'
import type { BoardTask } from './columns'

function task(overrides: Partial<BoardTask>): BoardTask {
  return { id: 'T01', projectId: 'ilgaemi', title: '제목', state: '할 일', role: '백엔드', docPath: 'd.md', deps: [], ...overrides }
}

const verifiedReview = task({ id: 'T09', title: 'hooks', state: '리뷰 대기', grade: 'verified', summary: '검증한 트리와 지금 트리가 같아요' })
const insufficientReview = task({ id: 'T11', title: 'SSE', state: '리뷰 대기', grade: 'insufficient', summary: '건너뛴 테스트가 1개 늘었어요' })

interface Calls {
  approve: number
  reject: unknown[]
}

function serve(tasks: BoardTask[], trees: Record<string, boolean> = { T09: true, T11: true }): Calls {
  const calls: Calls = { approve: 0, reject: [] }
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init?: RequestInit) => {
      if (url.startsWith('/api/projects/ilgaemi/tasks')) {
        return Promise.resolve(new Response(JSON.stringify({ projectId: 'ilgaemi', tasks, invalidDocuments: [] })))
      }
      const detail = /^\/api\/tasks\/(T\d+)\?/.exec(url)
      if (detail !== null && init?.method !== 'POST') {
        const found = tasks.find((item) => item.id === detail[1])
        return Promise.resolve(new Response(JSON.stringify({ task: found, tree: { same: trees[detail[1] ?? ''] ?? false } })))
      }
      if (url.includes('/approve')) {
        calls.approve += 1
        return Promise.resolve(new Response(JSON.stringify({ task: { ...verifiedReview, state: '완료' }, tree: { same: true } })))
      }
      if (url.includes('/reject')) {
        calls.reject.push(JSON.parse(String(init?.body)))
        return Promise.resolve(new Response(JSON.stringify({ task: { ...verifiedReview, state: '할 일' }, tree: { same: true } })))
      }
      return Promise.resolve(new Response('{}'))
    }),
  )
  return calls
}

function renderBoard() {
  render(
    <QueryClientProvider client={createQueryClient()}>
      <MemoryRouter initialEntries={['/projects/ilgaemi/board']}>
        <Routes>
          <Route path="/projects/:projectId/board" element={<BoardPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

async function column(name: string) {
  return screen.findByRole('region', { name: new RegExp(`^${name}`) })
}

describe('업무 보드', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('상태를 4개 열로 나누고 머리에 요약과 보드·기록 전환을 보인다', async () => {
    serve([task({ id: 'T05', state: '할 일' }), task({ id: 'T31', state: '진행 중' }), verifiedReview, task({ id: 'T03', state: '완료' })])
    renderBoard()

    expect(await screen.findByText('4개 중 1개 완료 · 리뷰 대기 1')).toBeInTheDocument()
    expect(within(await column('할 일')).getByText('T05')).toBeInTheDocument()
    expect(within(await column('진행 중')).getByText('T31')).toBeInTheDocument()
    expect(within(await column('리뷰 대기')).getByText('T09')).toBeInTheDocument()
    expect(within(await column('완료')).getByText('T03')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '기록' })).toHaveAttribute('href', '/projects/ilgaemi/history')
  })

  it('선행 대기 카드는 기다리는 업무 링크를, 질문 있음·막힘 카드는 이유 한 줄을 보인다', async () => {
    serve([
      task({ id: 'T10', state: '선행 대기', deps: [{ id: 'T09', state: '진행 중' }] }),
      task({ id: 'T12', state: '질문 있음', summary: '버전을 정해 주세요.' }),
      task({ id: 'T30', state: '막힘', summary: '서브모듈 경로에서 실패해요.' }),
    ])
    renderBoard()

    const todo = await column('할 일')
    expect(todo).toHaveTextContent('완료를 기다려요')
    expect(within(todo).getByRole('link', { name: 'T09' })).toHaveAttribute('href', '/projects/ilgaemi/tasks/T09')
    expect(todo).toHaveTextContent('버전을 정해 주세요.')
    expect(todo).toHaveTextContent('질문 있음')
    expect(await column('진행 중')).toHaveTextContent('서브모듈 경로에서 실패해요.')
  })

  it('검증됨이고 트리가 같은 카드에만 승인·반려가 있고 나머지는 자세히 보기다', async () => {
    serve([verifiedReview, insufficientReview], { T09: true, T11: true })
    renderBoard()

    const review = await column('리뷰 대기')
    await waitFor(() => expect(within(review).getByRole('button', { name: '승인' })).toBeInTheDocument())
    expect(within(review).getAllByRole('button', { name: '승인' })).toHaveLength(1)
    expect(within(review).getAllByRole('link', { name: '자세히 보기' })).toHaveLength(1)
  })

  it('트리가 달라졌으면 검증됨이어도 자세히 보기만 보인다', async () => {
    serve([verifiedReview], { T09: false })
    renderBoard()

    const review = await column('리뷰 대기')
    expect(await within(review).findByRole('link', { name: '자세히 보기' })).toBeInTheDocument()
    expect(within(review).queryByRole('button', { name: '승인' })).not.toBeInTheDocument()
  })

  it('승인을 누르면 승인 요청을 한 번 보낸다', async () => {
    const calls = serve([verifiedReview])
    const user = userEvent.setup()
    renderBoard()

    await user.click(await screen.findByRole('button', { name: '승인' }))

    await waitFor(() => expect(calls.approve).toBe(1))
  })

  it('반려는 사유를 적어야 보낼 수 있고 사유 칩을 함께 보낸다', async () => {
    const calls = serve([verifiedReview])
    const user = userEvent.setup()
    renderBoard()

    await user.click(await screen.findByRole('button', { name: '반려' }))
    const dialog = screen.getByRole('dialog')
    const submit = within(dialog).getByRole('button', { name: '반려' })
    expect(submit).toBeDisabled()

    await user.click(within(dialog).getByRole('button', { name: '테스트 부족' }))
    await user.type(within(dialog).getByRole('textbox', { name: '반려 사유' }), '실패 경로 테스트가 없어요')
    expect(submit).toBeEnabled()
    await user.click(submit)

    await waitFor(() => expect(calls.reject).toEqual([{ category: '테스트 부족', reason: '실패 경로 테스트가 없어요' }]))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
  })

  it('칸마다 일부만 보이고 더 보기로 나머지를 펼친다', async () => {
    const todos = Array.from({ length: 8 }, (_, index) => task({ id: `T${String(index + 10)}`, title: `일 ${index}` }))
    serve(todos)
    const user = userEvent.setup()
    renderBoard()

    const todo = await column('할 일')
    expect(within(todo).getAllByRole('listitem')).toHaveLength(5)
    await user.click(within(todo).getByRole('button', { name: '3개 더 보기' }))
    expect(within(todo).getAllByRole('listitem')).toHaveLength(8)
  })

  it('업무가 없으면 빈 화면 문장을 보인다', async () => {
    serve([])
    renderBoard()

    expect(await screen.findByText('아직 업무가 없어요')).toBeInTheDocument()
    expect(screen.getByText('볼트에 업무 문서를 추가하면 여기에 나타나요.')).toBeInTheDocument()
  })
})
