import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route as AppRoute, Routes } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import { demoProject, setupReport } from '../../test/setupReport'
import { homeActivities, homeProjects, inboxItems, inboxOf, questionDetail } from '../../test/home'
import { session } from '../../test/sessions'
import { HomePage } from './HomePage'
import { oldestFirst, type InboxTask } from './inbox'

vi.mock('./OfficePanel', () => ({ default: () => <div>오피스 그림</div> }))

type Route = unknown | ((init?: RequestInit) => Response)

const detailUrl = '/api/tasks/T12?project=ilgaemi'
const answerUrl = '/api/tasks/T12/answer?project=ilgaemi'
const activityUrl = '/api/projects/ilgaemi/activities?limit=30'
const directionUrl = '/api/projects/ilgaemi/direction-task'

function respond(overrides: Record<string, Route> = {}) {
  const routes: Record<string, Route> = {
    '/api/inbox': inboxOf(inboxItems()),
    '/api/projects': homeProjects(),
    '/api/sessions': { sessions: [] },
    [detailUrl]: questionDetail(),
    [activityUrl]: homeActivities(),
    ...overrides,
  }
  const fetchMock = vi.fn((url: string, init?: RequestInit) => {
    const route = routes[url] ?? {}
    return Promise.resolve(typeof route === 'function' ? (route as (init?: RequestInit) => Response)(init) : new Response(JSON.stringify(route), { status: 200 }))
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function renderHome() {
  render(
    <QueryClientProvider client={createQueryClient()}>
      <MemoryRouter>
        <Routes>
          <AppRoute path="/" element={<HomePage />} />
          <AppRoute path="/setup" element={<h1>첫 실행</h1>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

async function inboxRows(): Promise<HTMLElement[]> {
  const region = screen.getByRole('region', { name: '나에게 온 일' })
  const list = await within(region).findByRole('list')
  return Array.from(list.children) as HTMLElement[]
}

function answered(overrides: Partial<InboxTask>) {
  const detail = questionDetail()
  return () => new Response(JSON.stringify({ ...detail, question: null, task: { ...detail.task, ...overrides } }), { status: 200 })
}

describe('홈 화면', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('나에게 온 일을 오래 기다린 순으로 상태 배지, 기다린 시간, 행동과 함께 보여 준다', async () => {
    respond({ '/api/sessions': { sessions: [session()] } })
    renderHome()

    const rows = await inboxRows()
    expect(rows.map((row) => within(row).getByText(/^T\d+$/).textContent)).toEqual(['T12', 'T30', 'T09'])
    expect(rows[0]).toHaveTextContent('질문')
    expect(rows[0]).toHaveTextContent('23시간 기다림')
    expect(rows[1]).toHaveTextContent('막힘')
    expect(rows[1]).toHaveTextContent('git 임시 인덱스를 만들지 못했어요.')
    expect(within(rows[1]!).getByRole('link', { name: 'T30 지문 계산 보기' })).toHaveAttribute('href', '/projects/ilgaemi/tasks/T30')
    expect(rows[2]).toHaveTextContent('판정 대기')
    expect(rows[2]).toHaveTextContent('검사 통과')
    expect(within(rows[2]!).getByRole('link', { name: 'T09 훅 수신 판정하기' })).toHaveAttribute('href', '/projects/ilgaemi/tasks/T09')
    expect(await screen.findByText('확인할 일 3건 · 개미 1마리가 일하는 중이에요.')).toBeInTheDocument()
    expect(screen.getByRole('heading', { level: 1, name: '홈' })).toBeInTheDocument()
  })

  it.each([
    ['훅이 없으면', setupReport({ projects: [demoProject] })],
    ['프로젝트가 없으면', setupReport({ installed: true })],
  ])('%s 첫 실행으로 보낸다', async (_, report) => {
    respond({ '/api/setup': report })
    renderHome()

    expect(await screen.findByRole('heading', { name: '첫 실행' })).toBeInTheDocument()
  })

  it('답하지 않은 방향 질문을 나에게 온 일 맨 위에 보이고, 그 자리에서 답하면 사라진다', async () => {
    const user = userEvent.setup()
    let sentAnswers: unknown
    const fetchMock = respond({
      [directionUrl]: (init?: RequestInit) => {
        if (init?.method === 'PUT') {
          sentAnswers = JSON.parse(init.body as string)
        }
        return new Response(JSON.stringify({ taskId: 'T01', state: '할 일', answered: sentAnswers !== undefined }), { status: 200 })
      },
    })
    renderHome()

    expect(await screen.findByText(/^확인할 일 4건/)).toBeInTheDocument()
    const row = (await inboxRows())[0]!
    expect(row).toHaveTextContent('방향 질문에 답하기')
    expect(row).toHaveTextContent('T01')
    await user.click(within(row).getByRole('button', { name: '답하기' }))
    await user.type(within(row).getByRole('textbox', { name: '무엇을 만드나요?' }), '주문 앱')
    await user.click(within(row).getByRole('button', { name: '답 보내기' }))

    expect(await screen.findByText('답을 T01 업무에 적었어요.')).toBeInTheDocument()
    expect(sentAnswers).toEqual({ building: '주문 앱', mustKeep: '', mustNotDo: '' })
    expect(screen.queryByText('방향 질문에 답하기')).not.toBeInTheDocument()
    expect(screen.getByText(/^확인할 일 3건/)).toBeInTheDocument()
    expect(fetchMock).toHaveBeenCalledWith(directionUrl, expect.objectContaining({ method: 'PUT' }))
  })

  it.each([
    ['이미 답했으면', { taskId: 'T01', state: '할 일', answered: true }],
    ['첫 업무를 이미 시작했으면', { taskId: 'T01', state: '진행 중', answered: false }],
  ])('%s 방향 질문을 보이지 않는다', async (_, direction) => {
    const fetchMock = respond({ [directionUrl]: direction })
    renderHome()

    await inboxRows()
    await screen.findByText(/^확인할 일 3건/)
    await waitFor(() => expect(fetchMock.mock.calls.map(([url]) => url)).toContain(directionUrl))
    expect(screen.queryByText('방향 질문에 답하기')).not.toBeInTheDocument()
  })

  it('질문 행에서 선택지 버튼을 누르면 그 글이 바로 답으로 가고 결과를 알린다', async () => {
    const fetchMock = respond({ [answerUrl]: answered({ state: '할 일' }) })
    renderHome()
    const rows = await inboxRows()
    expect(await within(rows[0]!).findByText('속도와 재발송 중 무엇을 먼저 할까요?')).toBeInTheDocument()

    await userEvent.click(within(rows[0]!).getByRole('button', { name: '2. 속도 먼저' }))

    expect(await screen.findByText('답했어요. T12는 할 일로 돌아갔어요.')).toBeInTheDocument()
    const sent = fetchMock.mock.calls.find(([url]) => url === answerUrl)
    expect(sent?.[1]?.body).toBe(JSON.stringify({ text: '속도 먼저' }))
  })

  it('직접 답하기를 누르면 입력창이 펴지고 적은 글을 보낸다', async () => {
    const fetchMock = respond({ [answerUrl]: answered({ state: '할 일' }) })
    renderHome()
    const rows = await inboxRows()

    await userEvent.click(await within(rows[0]!).findByRole('button', { name: '직접 답하기' }))
    const send = within(rows[0]!).getByRole('button', { name: '답변 보내기' })
    expect(send).toBeDisabled()
    await userEvent.type(within(rows[0]!).getByRole('textbox', { name: 'T12 답변' }), ' 둘 다 해 주세요 ')
    await userEvent.click(send)

    expect(await screen.findByText('답했어요. T12는 할 일로 돌아갔어요.')).toBeInTheDocument()
    const sent = fetchMock.mock.calls.find(([url]) => url === answerUrl)
    expect(sent?.[1]?.body).toBe(JSON.stringify({ text: '둘 다 해 주세요' }))
  })

  it('선택지가 없는 질문은 답하기 버튼만 보인다', async () => {
    const detail = questionDetail()
    respond({ [detailUrl]: { ...detail, question: { text: '어떻게 할까요?', options: [] } } })
    renderHome()
    const rows = await inboxRows()

    expect(await within(rows[0]!).findByText('어떻게 할까요?')).toBeInTheDocument()
    expect(within(rows[0]!).getAllByRole('button').map((button) => button.textContent)).toEqual(['답하기'])
  })

  it('답을 보내지 못하면 그 행에 이유를 보이고 입력을 남긴다', async () => {
    respond({ [answerUrl]: () => new Response(JSON.stringify({ detail: '답변을 저장하지 못했어요.' }), { status: 500 }) })
    renderHome()
    const rows = await inboxRows()

    await userEvent.click(await within(rows[0]!).findByRole('button', { name: '직접 답하기' }))
    await userEvent.type(within(rows[0]!).getByRole('textbox'), '속도부터')
    await userEvent.click(within(rows[0]!).getByRole('button', { name: '답변 보내기' }))

    expect(await within(rows[0]!).findByRole('alert')).toHaveTextContent('답변을 저장하지 못했어요.')
    expect(within(rows[0]!).getByRole('textbox')).toHaveValue('속도부터')
  })

  it('활동을 최근 것부터 시각, 개미, 업무와 함께 보여 준다', async () => {
    respond()
    renderHome()

    const region = await screen.findByRole('region', { name: '활동' })
    const items = await within(region).findAllByRole('listitem')
    expect(items).toHaveLength(2)
    expect(items[0]).toHaveTextContent('백엔드 개미 · T09')
    expect(items[0]).toHaveTextContent('HookController.kt 고침 ×3')
    expect(items[1]).toHaveTextContent('명령 실패: ./gradlew test · 종료 코드 1')
    expect(items[1]).toHaveAttribute('data-failed', 'true')
  })

  it('활동을 불러오지 못해도 활동 칸에만 오류를 보인다', async () => {
    respond({ [activityUrl]: () => new Response('{}', { status: 400 }) })
    renderHome()

    const region = await screen.findByRole('region', { name: '활동' })
    expect(await within(region).findByRole('alert')).toHaveTextContent('활동을 불러오지 못했어요')
    expect(await inboxRows()).toHaveLength(3)
  })

  it('라이브 오피스를 크게 보기 링크와 함께 보여 주고 지금 일하는 개미 구역은 없다', async () => {
    respond()
    renderHome()

    const office = await screen.findByRole('region', { name: '라이브 오피스' })
    expect(await within(office).findByText('오피스 그림')).toBeInTheDocument()
    expect(within(office).getByRole('link', { name: '크게 보기' })).toHaveAttribute('href', '/office')
    expect(screen.queryByRole('region', { name: '지금 일하는 개미' })).not.toBeInTheDocument()
  })

  it('프로젝트 카드에 끝난 수, 상태별 개수, 다음 할 일을 보인다', async () => {
    respond({ '/api/inbox': inboxOf([]) })
    renderHome()

    const card = await screen.findByRole('region', { name: '프로젝트' })
    expect(await within(card).findByText('47개 중 3개 끝')).toBeInTheDocument()
    expect(card).toHaveTextContent('하는 중 3 · 판정 대기 2 · 질문 1 · 막힘 1')
    expect(card).toHaveTextContent('다음 할 일 · T05 GitHub Actions CI')
    expect(within(card).getByRole('progressbar')).toHaveAttribute('aria-valuenow', '6')
  })

  it('할 것과 활동이 없으면 빈 화면 문구를 보여 준다', async () => {
    respond({ '/api/inbox': inboxOf([]), [activityUrl]: { activities: [] } })
    renderHome()

    expect(await screen.findByText('지금은 할 게 없어요')).toBeInTheDocument()
    expect(screen.getByText('질문이나 판정할 일이 생기면 여기에 와요.')).toBeInTheDocument()
    expect(await screen.findByText('아직 활동이 없어요. 개미가 출근하면 한 줄씩 쌓여요.')).toBeInTheDocument()
  })

  it('데몬에 연결하지 못하면 안내를 보여 준다', async () => {
    vi.stubGlobal('fetch', vi.fn(() => Promise.reject(new TypeError('down'))))
    renderHome()

    expect(await screen.findByRole('alert', {}, { timeout: 6000 })).toHaveTextContent('일개미 데몬에 연결할 수 없어요')
  }, 10_000)
})

describe('기다린 순 정렬', () => {
  it('기다린 시간이 모르는 업무를 맨 앞에 둔다', () => {
    const base = inboxItems()[0]!
    const sorted = oldestFirst([
      { ...base, id: 'B', waitingSince: 200 },
      { ...base, id: 'C', waitingSince: 100 },
      { ...base, id: 'A', waitingSince: null },
    ])
    expect(sorted.map((item) => item.id)).toEqual(['A', 'C', 'B'])
  })
})
