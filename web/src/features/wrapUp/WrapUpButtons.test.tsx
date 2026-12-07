import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import dailyNote from '../../test/fixtures/wrap-up/daily-summary.md?raw'
import { WrapUpButtons } from './WrapUpButtons'

const dailyUrl = '/api/projects/demo/daily-summary'
const checkUrl = '/api/projects/demo/direction-check'

const summary = (result: string) => ({ projectId: 'demo', date: '2026-12-05', path: '일지/2026-12-05.md', result, content: dailyNote })
const check = (created: boolean) => ({ projectId: 'demo', taskId: 'T41', title: '방향 점검 2026-12-05', date: '2026-12-05', created, reportPath: '회의/2026-12-05-방향-점검.md' })

function serve(routes: Record<string, unknown>, statuses: Record<string, number> = {}) {
  const fetchMock = vi.fn((url: string, init?: RequestInit) => {
    void init
    return Promise.resolve(new Response(JSON.stringify(routes[url] ?? {}), { status: statuses[url] ?? 200 }))
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function renderButtons(projectIds = ['demo']) {
  render(
    <QueryClientProvider client={createQueryClient()}>
      <MemoryRouter>
        <WrapUpButtons projectIds={projectIds} />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

const posts = (fetchMock: ReturnType<typeof serve>) => fetchMock.mock.calls.filter(([, init]) => init?.method === 'POST').map(([url]) => url)

describe('오늘 정리·방향 점검 버튼', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('누르기 전에는 아무것도 만들지 않는다', () => {
    const fetchMock = serve({})
    renderButtons()

    expect(screen.getByRole('button', { name: '오늘 정리' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '방향 점검' })).toBeInTheDocument()
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it('프로젝트가 없으면 버튼이 없다', () => {
    serve({})
    renderButtons([])

    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })

  it.each([
    ['created', '일지를 만들었어요.'],
    ['updated', '일지를 새로 고쳤어요.'],
    ['unchanged', '바뀐 게 없어요.'],
  ])('오늘 정리 결과가 %s이면 알리고 일지 경로와 내용을 보인다', async (result, message) => {
    const fetchMock = serve({ [dailyUrl]: summary(result) })
    renderButtons()

    await userEvent.click(screen.getByRole('button', { name: '오늘 정리' }))

    const dialog = await screen.findByRole('dialog', { name: '오늘 정리' })
    expect(await within(dialog).findByText(message)).toBeInTheDocument()
    expect(within(dialog).getByText('일지/2026-12-05.md')).toBeInTheDocument()
    expect(within(dialog).getByRole('heading', { name: '남은 일' })).toBeInTheDocument()
    expect(within(dialog).getByText('T31 ProcessRunner · 서브모듈 경로 확인')).toBeInTheDocument()
    expect(posts(fetchMock)).toEqual([dailyUrl])

    await userEvent.click(within(dialog).getByRole('button', { name: '닫기' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it.each([
    [true, '방향 점검 업무를 만들었어요.'],
    [false, '오늘 방향 점검은 T41이에요.'],
  ])('방향 점검(새로 만듦: %s)은 업무 링크와 출근 버튼으로 이어진다', async (created, message) => {
    const user = userEvent.setup()
    serve({ [checkUrl]: check(created) })
    renderButtons()

    await user.click(screen.getByRole('button', { name: '방향 점검' }))

    const dialog = await screen.findByRole('dialog', { name: '방향 점검' })
    expect(await within(dialog).findByText(message)).toBeInTheDocument()
    expect(within(dialog).getByRole('link', { name: 'T41 방향 점검 2026-12-05' })).toHaveAttribute('href', '/projects/demo/tasks/T41')
    await user.click(within(dialog).getByRole('button', { name: '출근시키기' }))
    expect(await window.navigator.clipboard.readText()).toBe('ilgaemi start T41 --project demo')
  })

  it('프로젝트가 둘 이상이면 고른 프로젝트에만 만든다', async () => {
    const fetchMock = serve({ '/api/projects/shop/daily-summary': summary('created') })
    renderButtons(['demo', 'shop'])

    await userEvent.click(screen.getByRole('button', { name: '오늘 정리' }))
    expect(fetchMock).not.toHaveBeenCalled()
    await userEvent.click(within(screen.getByRole('group', { name: '오늘 정리할 프로젝트' })).getByRole('button', { name: 'shop' }))

    expect(await screen.findByRole('dialog', { name: '오늘 정리' })).toBeInTheDocument()
    await waitFor(() => expect(posts(fetchMock)).toEqual(['/api/projects/shop/daily-summary']))
  })

  it('실패하면 이유와 다시 시도를 보이고 다시 누르면 한 번 더 보낸다', async () => {
    const fetchMock = serve({ [dailyUrl]: { detail: '문서 폴더를 읽을 수 없어요.' } }, { [dailyUrl]: 500 })
    renderButtons()

    await userEvent.click(screen.getByRole('button', { name: '오늘 정리' }))
    const dialog = await screen.findByRole('dialog', { name: '오늘 정리' })
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('문서 폴더를 읽을 수 없어요.')
    await userEvent.click(within(dialog).getByRole('button', { name: '다시 시도' }))

    await waitFor(() => expect(posts(fetchMock)).toEqual([dailyUrl, dailyUrl]))
  })

  it('Esc로 닫는다', async () => {
    serve({ [dailyUrl]: summary('created') })
    renderButtons()

    await userEvent.click(screen.getByRole('button', { name: '오늘 정리' }))
    await screen.findByRole('dialog')
    await userEvent.keyboard('{Escape}')

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
})
