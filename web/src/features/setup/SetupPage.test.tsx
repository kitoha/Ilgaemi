import { QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import { queryKeys, type SetupReport } from '../../api/queries'
import { HomePage } from '../home/HomePage'
import { SetupPage } from './SetupPage'

const project = { name: 'ilgaemi', root: '/r', vault: '/v', problems: [] }

function report(overrides: { projects?: SetupReport['projects']; installed?: boolean }): SetupReport {
  return {
    daemon: { url: 'http://127.0.0.1:7420', port: 7420 },
    config: { path: '/home/me/.ilgaemi/config.yml', error: null, restartRequired: [] },
    projects: overrides.projects ?? [],
    hooks: { settingsPath: '/home/me/.claude/settings.json', installed: overrides.installed ?? false, missingEvents: [], error: null },
  }
}

let current: SetupReport

function renderAt(path: string) {
  vi.stubGlobal(
    'fetch',
    vi.fn(() => Promise.resolve(new Response(JSON.stringify(current), { status: 200 }))),
  )
  const queryClient = createQueryClient()
  const router = createMemoryRouter(
    [
      { path: '/', element: <HomePage /> },
      { path: '/setup', element: <SetupPage /> },
    ],
    { initialEntries: [path] },
  )
  render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return { queryClient, router }
}

describe('첫 실행 화면', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('프로젝트가 없으면 세 단계를 보이고 프로젝트 등록만 지금 할 일로 강조한다', async () => {
    current = report({})
    renderAt('/setup')

    expect(await screen.findByRole('heading', { name: '일개미를 시작해요' })).toBeInTheDocument()
    const steps = screen.getAllByRole('listitem')
    expect(steps).toHaveLength(3)
    expect(within(steps[0]!).getByText('완료')).toBeInTheDocument()
    expect(within(steps[0]!).getByText('127.0.0.1:7420')).toBeInTheDocument()
    expect(within(steps[1]!).getByText('지금 할 일')).toBeInTheDocument()
    expect(steps[1]).toHaveAttribute('aria-current', 'step')
    expect(steps[2]).not.toHaveAttribute('aria-current')
    expect(within(steps[2]!).queryByText('지금 할 일')).not.toBeInTheDocument()
    expect(within(steps[1]!).getByText('/home/me/.ilgaemi/config.yml')).toBeInTheDocument()
    expect(within(steps[1]!).getByText(/name: ilgaemi/)).toBeInTheDocument()
    expect(within(steps[2]!).getByText('ilgaemi install-hooks')).toBeInTheDocument()
  })

  it('복사 버튼이 설정 파일 경로와 훅 설치 명령을 클립보드에 넣는다', async () => {
    const user = userEvent.setup()
    current = report({})
    renderAt('/setup')
    await screen.findByRole('heading', { name: '일개미를 시작해요' })

    await user.click(screen.getByRole('button', { name: '경로 복사' }))
    expect(await navigator.clipboard.readText()).toBe('/home/me/.ilgaemi/config.yml')
    expect(screen.getByRole('button', { name: '복사했어요' })).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '복사' }))
    expect(await navigator.clipboard.readText()).toBe('ilgaemi install-hooks')
  })

  it('설정이 바뀌면 새로고침 없이 다음 단계가 지금 할 일이 된다', async () => {
    current = report({})
    const { queryClient } = renderAt('/setup')
    await screen.findByRole('heading', { name: '일개미를 시작해요' })

    current = report({ projects: [project] })
    await act(() => queryClient.invalidateQueries({ queryKey: queryKeys.setup() }))

    await waitFor(() => {
      const steps = screen.getAllByRole('listitem')
      expect(within(steps[2]!).getByText('지금 할 일')).toBeInTheDocument()
    })
    expect(screen.getByText(/를 등록했어요/)).toBeInTheDocument()
  })

  it('모든 단계가 끝나면 오늘 볼 것으로 넘어간다', async () => {
    current = report({ projects: [project] })
    const { queryClient, router } = renderAt('/setup')
    await screen.findByRole('heading', { name: '일개미를 시작해요' })

    current = report({ projects: [project], installed: true })
    await act(() => queryClient.invalidateQueries({ queryKey: queryKeys.setup() }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })

  it('오늘 볼 것에 들어오면 프로젝트나 훅이 없을 때 첫 실행으로 보낸다', async () => {
    current = report({ projects: [project] })
    const { router } = renderAt('/')

    await waitFor(() => expect(router.state.location.pathname).toBe('/setup'))
  })

  it('프로젝트와 훅이 모두 있으면 오늘 볼 것을 그대로 보여 준다', async () => {
    current = report({ projects: [project], installed: true })
    const { router } = renderAt('/')

    expect(await screen.findByRole('heading', { name: '오늘 볼 것', level: 1 })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/')
  })

  it('설정 파일을 읽지 못한 이유를 알려 준다', async () => {
    current = { ...report({}), config: { path: '/c.yml', error: 'bad yaml', restartRequired: [] } }
    renderAt('/setup')

    expect(await screen.findByRole('alert')).toHaveTextContent('bad yaml')
  })
})
