import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import { queryKeys } from '../../api/queries'
import { session } from '../../test/sessions'
import type { SessionSummary } from '../sessions/types'
import { StartButton } from './StartButton'

interface Server {
  sessions: SessionSummary[]
}

function serve({ projects = ['ilgaemi'], sessions = [] }: { projects?: string[]; sessions?: SessionSummary[] } = {}): Server {
  const server: Server = { sessions }
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) =>
      Promise.resolve(
        new Response(JSON.stringify(url === '/api/projects' ? projects.map((id) => ({ id, total: 0, counts: {} })) : { sessions: server.sessions })),
      ),
    ),
  )
  return server
}

function renderButton(waitingOn: string[] = []) {
  const user = userEvent.setup()
  const client = createQueryClient()
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <StartButton projectId="ilgaemi" taskId="T42" waitingOn={waitingOn} />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  const settled = () => waitFor(() => expect(client.isFetching()).toBe(0))
  return { user, client, settled }
}

const arrived = session({ id: 's42', taskId: 'T42' })

describe('출근 버튼', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('누르면 출근 명령을 복사하고 출근을 기다린다', async () => {
    serve()
    const { user, settled } = renderButton()
    await settled()

    await user.click(screen.getByRole('button', { name: '출근시키기' }))

    expect(await window.navigator.clipboard.readText()).toBe('ilgaemi start T42')
    expect(screen.getByText('출근 기다리는 중')).toBeInTheDocument()
    expect(screen.getByText('명령을 복사했어요. 터미널에 붙여넣으면 개미가 출근해요.')).toBeInTheDocument()
    expect(screen.getByText('ilgaemi start T42')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '다시 복사' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '출근시키기' })).not.toBeInTheDocument()
  })

  it('기다리는 동안 그 업무의 세션이 들어오면 출근했다고 알려 준다', async () => {
    const server = serve({ sessions: [session({ id: 'other', taskId: 'T01' }), session({ id: 'elsewhere', projectId: 'shop-api', taskId: 'T42' })] })
    const { user, client, settled } = renderButton()
    await settled()
    await user.click(screen.getByRole('button', { name: '출근시키기' }))
    expect(screen.queryByText('출근했어요')).not.toBeInTheDocument()

    server.sessions = [...server.sessions, arrived]
    await client.invalidateQueries({ queryKey: queryKeys.sessions() })

    expect(await screen.findByText('출근했어요')).toBeInTheDocument()
    expect(screen.getByText(/백엔드 개미/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '세션 보기' })).toHaveAttribute('href', '/sessions')
    expect(screen.queryByText('출근 기다리는 중')).not.toBeInTheDocument()
  })

  it('이미 출근한 개미가 있으면 버튼 대신 그 세션을 보인다', async () => {
    serve({ sessions: [arrived] })
    renderButton()

    expect(await screen.findByText('출근했어요')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '출근시키기' })).not.toBeInTheDocument()
  })

  it('퇴근한 세션만 있으면 다시 출근시킬 수 있다', async () => {
    serve({ sessions: [session({ taskId: 'T42', state: 'ended', endedAt: new Date().toISOString() })] })
    const { settled } = renderButton()
    await settled()

    expect(screen.getByRole('button', { name: '출근시키기' })).toBeInTheDocument()
  })

  it('프로젝트가 둘 이상이면 다른 프로젝트의 같은 번호가 시작되지 않게 프로젝트를 붙인다', async () => {
    serve({ projects: ['ilgaemi', 'shop-api'] })
    const { user, settled } = renderButton()
    await settled()

    await user.click(screen.getByRole('button', { name: '출근시키기' }))

    expect(await window.navigator.clipboard.readText()).toBe('ilgaemi start T42 --project ilgaemi')
  })

  it('먼저 끝낼 업무가 남았으면 버튼을 끄고 이유를 보인다', async () => {
    serve()
    const { settled } = renderButton(['T07', 'T09'])
    await settled()

    expect(screen.getByRole('button', { name: '출근시키기' })).toBeDisabled()
    expect(screen.getByText('T07, T09가 끝나면 시작할 수 있어요.')).toBeInTheDocument()
  })

  it('복사가 안 되면 명령을 보이고 직접 복사하라고 알려 준다', async () => {
    serve()
    const { user, settled } = renderButton()
    await settled()
    vi.spyOn(window.navigator.clipboard, 'writeText').mockRejectedValue(new Error('denied'))

    await user.click(screen.getByRole('button', { name: '출근시키기' }))

    expect(screen.getByText('직접 복사해 주세요.')).toBeInTheDocument()
    expect(screen.getByText('ilgaemi start T42')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '다시 복사' }))
    expect(screen.getByText('직접 복사해 주세요.')).toBeInTheDocument()
  })
})

describe('프로젝트 이름에 빈칸이 있을 때', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('셸에서 한 인자가 되게 따옴표로 감싼다', async () => {
    serve({ projects: ["my shop's", 'ilgaemi'] })
    const user = userEvent.setup()
    const client = createQueryClient()
    render(
      <QueryClientProvider client={client}>
        <MemoryRouter>
          <StartButton projectId="my shop's" taskId="T42" waitingOn={[]} />
        </MemoryRouter>
      </QueryClientProvider>,
    )
    await waitFor(() => expect(client.isFetching()).toBe(0))

    await user.click(screen.getByRole('button', { name: '출근시키기' }))

    expect(await window.navigator.clipboard.readText()).toBe(`ilgaemi start T42 --project 'my shop'\\''s'`)
  })
})
