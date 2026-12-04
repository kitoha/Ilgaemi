import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import { boardTask as task } from '../../test/board'
import { BoardPage } from './BoardPage'
import type { BoardTask } from './columns'

const verifiedReview = task({ id: 'T09', title: 'hooks', state: '리뷰 대기', grade: 'verified', treeSame: true, summary: '검증한 트리와 지금 트리가 같아요', approval: { blockedReason: null } })
const insufficientReview = task({ id: 'T11', title: 'SSE', state: '리뷰 대기', grade: 'insufficient', treeSame: true, summary: '건너뛴 테스트가 1개 늘었어요' })

interface Calls {
  approve: number
  reject: unknown[]
}

function serve(tasks: BoardTask[], invalidDocuments: unknown[] = []): Calls {
  const calls: Calls = { approve: 0, reject: [] }
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init?: RequestInit) => {
      if (url.startsWith('/api/projects/ilgaemi/tasks')) {
        return Promise.resolve(new Response(JSON.stringify({ projectId: 'ilgaemi', tasks, invalidDocuments })))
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
    serve([verifiedReview, insufficientReview])
    renderBoard()

    const review = await column('리뷰 대기')
    await waitFor(() => expect(within(review).getByRole('button', { name: '승인' })).toBeInTheDocument())
    expect(within(review).getAllByRole('button', { name: '승인' })).toHaveLength(1)
    expect(within(review).getAllByRole('link', { name: '자세히 보기' })).toHaveLength(1)
  })

  it('트리가 달라졌으면 검증됨이어도 자세히 보기만 보인다', async () => {
    serve([{ ...verifiedReview, treeSame: false, approval: { blockedReason: '검증한 뒤 파일이 바뀌었어요.' } }])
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

    await waitFor(() => expect(calls.reject).toEqual([{ category: 'test-missing', reason: '실패 경로 테스트가 없어요' }]))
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

  it('문서 오류는 보드 위에 카드로 모아 위치와 고칠 방법을 보이고 경로를 복사한다', async () => {
    const user = userEvent.setup()
    const writeText = vi.fn().mockResolvedValue(undefined)
    vi.spyOn(navigator.clipboard, 'writeText').mockImplementation(writeText)
    serve(
      [
        task({ id: 'T19', title: '볼트 감시', state: '완료됨', docPath: '업무/T19-볼트.md', documentError: "state '완료됨'는 알 수 없는 상태예요. 할 일 | 완료 중 하나로 고쳐 주세요" }),
        task({ id: 'T09', title: 'hooks 수신', docPath: '업무/T09-훅.md' }),
      ],
      [{ docPath: '업무/T09-훅 2.md', reason: 'id T09가 업무/T09-훅.md 와 겹쳐요' }],
    )
    renderBoard()

    const problems = await screen.findByRole('region', { name: /^문서 오류/ })
    expect(within(problems).getAllByText('문서 오류').length).toBeGreaterThanOrEqual(2)
    expect(within(problems).getByText('없는 state 값이에요: "완료됨". 할 일, 완료 중 하나로 고쳐 주세요.')).toBeInTheDocument()
    expect(within(problems).getByText('업무/T19-볼트.md')).toBeInTheDocument()
    expect(within(problems).getByText(/같은 ID가 두 문서에 있어요/)).toBeInTheDocument()

    await user.click(within(problems).getByRole('button', { name: '두 문서 경로 복사' }))
    expect(writeText).toHaveBeenCalledWith('업무/T09-훅.md\n업무/T09-훅 2.md')
  })

  it('문서 오류가 없으면 문서 오류 영역이 없다', async () => {
    serve([task({ id: 'T01' })])
    renderBoard()

    await column('할 일')
    expect(screen.queryByRole('region', { name: /^문서 오류/ })).not.toBeInTheDocument()
  })

  it('프로젝트가 없으면 오늘 볼 것으로 돌아가는 링크를 준다', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve(new Response(JSON.stringify({ status: 404, detail: '등록되지 않은 프로젝트예요' }), { status: 404 }))),
    )
    renderBoard()

    expect(await screen.findByRole('alert')).toHaveTextContent('이 프로젝트를 찾을 수 없어요')
    expect(screen.getByRole('link', { name: '오늘 볼 것으로 돌아가기' })).toHaveAttribute('href', '/')
  })

  it('데몬에 닿지 않으면 다시 불러오기 버튼으로 다시 읽는다', async () => {
    const user = userEvent.setup()
    let reachable = false
    vi.stubGlobal(
      'fetch',
      vi.fn(() =>
        reachable
          ? Promise.resolve(new Response(JSON.stringify({ projectId: 'ilgaemi', tasks: [task({ id: 'T01' })], invalidDocuments: [] })))
          : Promise.resolve(new Response(JSON.stringify({ status: 400, detail: '요청 오류' }), { status: 400 })),
      ),
    )
    renderBoard()

    await user.click(await screen.findByRole('button', { name: '다시 불러오기' }))
    reachable = true
    await user.click(screen.getByRole('button', { name: '다시 불러오기' }))

    expect(await column('할 일')).toBeInTheDocument()
  })

  it('할 일 카드에만 출근 버튼이 있고, 먼저 끝낼 업무가 남으면 꺼 둔다', async () => {
    serve([
      task({ id: 'T01', title: '할 일 업무' }),
      task({ id: 'T02', title: '기다리는 업무', state: '선행 대기', deps: [{ id: 'T01', title: '할 일 업무', state: '할 일' }] }),
      task({ id: 'T03', title: '하는 업무', state: '진행 중' }),
    ])
    renderBoard()

    const todo = await column('할 일')
    await within(todo).findByText('할 일 업무')
    const buttons = within(todo).getAllByRole('button', { name: '출근시키기' })
    expect(buttons).toHaveLength(2)
    expect(buttons.filter((button) => button.hasAttribute('disabled'))).toHaveLength(1)
    expect(within(todo).getByText('T01이 끝나면 시작할 수 있어요.')).toBeInTheDocument()
    expect(within(await column('진행 중')).queryByRole('button', { name: '출근시키기' })).not.toBeInTheDocument()
  })
})
