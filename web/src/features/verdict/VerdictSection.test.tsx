import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import cardJson from '../../test/fixtures/verdict/card.json?raw'
import { inboxItems, inboxOf } from '../../test/home'
import { VerdictSection } from './VerdictSection'
import type { VerdictCard } from './verdict'

const fixture = () => JSON.parse(cardJson) as VerdictCard

function serve(card: VerdictCard, routes: Record<string, unknown> = {}) {
  const fetchMock = vi.fn((url: string, init?: RequestInit) => {
    void init
    const body = url.startsWith('/api/tasks/T12/verdict-card') ? card : (routes[url] ?? {})
    return Promise.resolve(new Response(JSON.stringify(body)))
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function renderVerdict() {
  render(
    <QueryClientProvider client={createQueryClient()}>
      <MemoryRouter>
        <VerdictSection projectId="ilgaemi" taskId="T12" reviewing verifying={false} skip={undefined} onShowSkip={() => {}} />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

const part = (name: string) => screen.getByRole('region', { name })

describe('판정 카드', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('해결, 바뀐 곳, 근거, 남은 일을 한 장에 보인다', async () => {
    serve(fixture())
    renderVerdict()

    expect(await screen.findByRole('heading', { level: 1, name: /T12\s+알림 개선/ })).toHaveFocus()
    expect(part('해결')).toHaveTextContent('훅을 한 트랜잭션으로 저장')
    expect(within(part('해결')).getByLabelText('커밋 a1b2c3d')).toBeInTheDocument()
    expect(part('해결')).toHaveTextContent('개미가 적은 확인: 응답 2.1초 → 0.3초, 테스트 추가')
    expect(within(part('바뀐 곳')).getAllByRole('listitem').map((item) => item.textContent)).toEqual(['server/ingest4개', '맨 위 폴더1개'])
    const checks = within(part('근거 (기계가 확인)')).getAllByRole('listitem')
    expect(checks[0]).toHaveTextContent('✓전체 검사 통과 · 테스트 214개')
    expect(checks[1]).toHaveTextContent('✓검사한 코드와 지금 코드가 같아요 · 3f9a1c2')
    expect(checks[2]).toHaveTextContent('✓검토 개미 의견 있음재시도가 없음. 다음에 남김')
    expect(part('남은 일')).toHaveTextContent('실패한 알림 재발송')
  })

  it('검토 의견·남은 일·바뀐 파일이 없고 근거가 모자라면 그대로 알린다', async () => {
    const card = fixture()
    serve({
      ...card,
      review: null,
      next: [],
      changes: { areas: [], total: 0 },
      evidence: { grade: 'insufficient', gradeReason: '테스트가 1개 줄었어요', testCount: 213, verifiedTree: '3f9a1c2d', currentTree: 'ffff', treeSame: false },
    })
    renderVerdict()

    const checks = within(await screen.findByRole('region', { name: '근거 (기계가 확인)' })).getAllByRole('listitem')
    expect(checks[0]).toHaveTextContent('!근거 부족 · 테스트 213개테스트가 1개 줄었어요')
    expect(checks[1]).toHaveTextContent('!검사한 뒤 코드가 바뀌었어요')
    expect(checks[2]).toHaveTextContent('!검토 개미 의견이 없어요')
    expect(part('바뀐 곳')).toHaveTextContent('바뀐 파일이 없어요')
    expect(screen.queryByRole('region', { name: '남은 일' })).not.toBeInTheDocument()
  })

  it('승인할 수 없으면 서버가 준 이유를 보이고 승인만 막는다', async () => {
    serve({ ...fixture(), approvable: false, blockedReason: '검사한 뒤 파일이 바뀌었어요.' })
    renderVerdict()

    expect(await screen.findByRole('button', { name: '승인' })).toBeDisabled()
    expect(screen.getByRole('status')).toHaveTextContent('검사한 뒤 파일이 바뀌었어요.')
    expect(screen.getByRole('button', { name: '다시 검사' })).toBeEnabled()
    for (const name of ['방향 고치기', '고쳐 오기', '다음 일']) {
      expect(screen.getByRole('button', { name })).toBeEnabled()
    }
  })

  it('다음 일은 남은 일을 고른 뒤 채운 새 업무 폼을 열고, 만들면 다음 판정으로 이어 준다', async () => {
    const user = userEvent.setup()
    const card = fixture()
    const review = inboxItems().find((task) => task.state === '리뷰 대기')!
    const fetchMock = serve(card, {
      '/api/inbox': inboxOf([review]),
      '/api/projects/ilgaemi/tasks': { task: { ...card.task, id: 'T43' } },
    })
    renderVerdict()

    await user.click(await screen.findByRole('button', { name: '다음 일' }))
    await user.click(within(screen.getByRole('dialog', { name: '어떤 일을 이어서 할까요?' })).getByRole('button', { name: '실패한 알림 재발송' }))
    const form = screen.getByRole('dialog', { name: '새 업무' })
    expect(within(form).getByRole('textbox', { name: '무엇을 할까요?' })).toHaveValue('실패한 알림 재발송')
    expect(within(form).getByRole('textbox', { name: '설명' })).toHaveValue('T12 알림 개선에서 남긴 일이에요.')
    await user.click(within(form).getByRole('button', { name: '만들기' }))
    await user.click(await within(form).findByRole('button', { name: '닫기' }))

    expect(screen.getByText('T43을 만들었어요')).toBeInTheDocument()
    expect(await screen.findByRole('link', { name: '다음 판정 T09' })).toHaveAttribute('href', '/projects/ilgaemi/tasks/T09')
    const verdictPosts = fetchMock.mock.calls.filter(([url, init]) => init?.method === 'POST' && url.startsWith('/api/tasks/'))
    expect(verdictPosts).toEqual([])
  })
})
