import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import { createQueryClient } from '../../api/queryClient'
import { OfficePage } from './OfficePage'

vi.mock('./atlas', () => ({ loadOfficeAssets: () => new Promise(() => {}) }))

function renderPage(projects: unknown[]) {
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(new Response(JSON.stringify(projects)))))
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
    expect(cards.getByText('진행률 40% · 10개 중 4개 완료')).toBeInTheDocument()
  })

  it('프로젝트가 없으면 다음에 할 일을 알려 준다', async () => {
    renderPage([])

    expect(await screen.findByText(/등록된 프로젝트가 없어요/)).toBeInTheDocument()
  })
})
