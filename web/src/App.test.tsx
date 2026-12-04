import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClientProvider } from '@tanstack/react-query'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { createQueryClient } from './api/queryClient'
import { App } from './App'
import { appRoutes } from './routes'
import { demoProject, hookBundles } from './test/setupReport'

class IdleEventSource {
  readyState = 0
  onopen = null
  onerror = null
  addEventListener() {}
  close() {}
}

function renderApp(routes: typeof appRoutes, path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return router
}

describe('앱 셸', () => {
  beforeEach(() => {
    window.localStorage.clear()
    vi.stubGlobal('EventSource', IdleEventSource)
    vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(new Response('[]', { status: 200 }))))
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('홈 화면에 빈 상태 문장과 사이드바를 보여준다', async () => {
    renderApp(appRoutes, '/')

    expect(screen.getByRole('navigation', { name: '주요 메뉴' })).toBeInTheDocument()
    expect(await screen.findByText('오늘 볼 것이 없어요')).toBeInTheDocument()
    expect(screen.getByRole('region', { name: '알림' })).toBeInTheDocument()
  })

  it('사이드바 세션 메뉴에 일하는 중인 세션 수를 보여준다', async () => {
    const working = { state: 'active', filesEditedWithoutTask: 0 }
    const orphan = { state: 'active', filesEditedWithoutTask: 3 }
    const ended = { state: 'ended', filesEditedWithoutTask: 0 }
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve(new Response(JSON.stringify({ sessions: [working, working, orphan, ended] }), { status: 200 }))),
    )

    renderApp(appRoutes, '/')

    expect(await screen.findByRole('link', { name: /^세션\s*2$/ })).toBeInTheDocument()
  })

  it('업무 상세도 사이드바 안에서 보이고 불러오는 동안 업무 ID를 보여준다', () => {
    vi.stubGlobal('fetch', vi.fn(() => new Promise<Response>(() => undefined)))
    renderApp(appRoutes, '/projects/ilgaemi/tasks/T31')

    expect(screen.getByRole('navigation', { name: '주요 메뉴' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'T31' })).toBeInTheDocument()
    expect(screen.getByText('불러오는 중이에요.')).toBeInTheDocument()
    expect(screen.queryByText(/Unexpected Application Error/)).not.toBeInTheDocument()
  })

  it('모르는 주소는 사이드바가 남은 채 찾을 수 없어요 화면을 보여준다', async () => {
    const user = userEvent.setup()
    renderApp(appRoutes, '/no/such/page')

    expect(screen.getByRole('navigation', { name: '주요 메뉴' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: '찾을 수 없어요' })).toBeInTheDocument()
    expect(screen.queryByText(/Unexpected Application Error/)).not.toBeInTheDocument()

    await user.click(within(screen.getByRole('navigation', { name: '주요 메뉴' })).getByRole('link', { name: '오늘 볼 것' }))
    expect(screen.getByRole('heading', { name: '오늘 볼 것', level: 1 })).toBeInTheDocument()
  })

  it('연결을 시작하기 전에는 연결 대기 중으로 보인다', () => {
    renderApp(appRoutes, '/')

    expect(screen.getByRole('status')).toHaveTextContent('연결 대기 중')
  })

  it('프로젝트 화면에 들어가면 그 프로젝트를 기억해 업무와 기록 메뉴가 같은 프로젝트로 간다', async () => {
    const user = userEvent.setup()
    const routes = [
      {
        path: '/',
        element: <App />,
        children: [
          { index: true, element: <p>홈</p> },
          { path: 'projects/:projectId/board', element: <p>보드</p> },
        ],
      },
    ]
    renderApp(routes, '/projects/ilgaemi/board')

    expect(screen.getByRole('link', { name: '업무' })).toHaveAttribute('href', '/projects/ilgaemi/board')
    expect(screen.getByRole('link', { name: '기록' })).toHaveAttribute('href', '/projects/ilgaemi/history')

    await user.click(screen.getByRole('link', { name: '오늘 볼 것' }))
    expect(screen.getByRole('link', { name: '업무' })).toHaveAttribute('href', '/projects/ilgaemi/board')
  })

  it('저장된 프로젝트가 없으면 프로젝트 목록의 첫 프로젝트를 쓴다', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(() =>
        Promise.resolve(
          new Response(JSON.stringify([{ id: 'first' }, { id: 'second' }]), {
            status: 200,
            headers: { 'Content-Type': 'application/json' },
          }),
        ),
      ),
    )
    renderApp(appRoutes, '/')

    expect(await screen.findByRole('link', { name: '업무' })).toHaveAttribute('href', '/projects/first/board')
  })

  it('업무 상세 주소에서는 뒤로가기와 브레드크럼을 보여준다', () => {
    const routes = [
      {
        path: '/',
        element: <App />,
        children: [{ path: 'projects/:projectId/tasks/:taskId', element: <p>상세</p> }],
      },
    ]
    renderApp(routes, '/projects/ilgaemi/tasks/T09')

    expect(screen.getByRole('navigation', { name: '브레드크럼' })).toHaveTextContent('업무/T09')
    expect(screen.getByText('상세')).toBeInTheDocument()
  })

  it('다른 화면에서는 브레드크럼이 없다', () => {
    renderApp(appRoutes, '/sessions')

    expect(screen.queryByRole('navigation', { name: '브레드크럼' })).not.toBeInTheDocument()
  })

  describe('훅 꺼짐 경고 띠', () => {
    function setupReport(installed: boolean, projects = 1) {
      return {
        daemon: { url: 'http://127.0.0.1:7420', port: 7420 },
        config: { path: '/home/config.yml', error: null, restartRequired: [] },
        projects: Array.from({ length: projects }, () => demoProject),
        hooks: { settingsPath: '/s.json', installed, missingEvents: [], error: null, bundles: hookBundles(undefined, installed) },
      }
    }

    function serveSetup(state: { installed: boolean; installs: number; installStatus: number }, projects = 1) {
      vi.stubGlobal(
        'fetch',
        vi.fn((url: string, init?: RequestInit) => {
          if (url.startsWith('/api/admin/install-hooks') && init?.method === 'POST') {
            state.installs += 1
            if (state.installStatus === 200) {
              state.installed = true
            }
            return Promise.resolve(
              new Response(JSON.stringify(state.installStatus === 200 ? { added: [], updated: [] } : { status: 500, detail: '실패' }), { status: state.installStatus }),
            )
          }
          if (url.startsWith('/api/setup')) {
            return Promise.resolve(new Response(JSON.stringify(setupReport(state.installed, projects)), { status: 200 }))
          }
          return Promise.resolve(new Response('[]', { status: 200 }))
        }),
      )
    }

    it('훅이 꺼져 있으면 맨 위에 경고와 다시 설치 버튼을 보이고, 설치하면 저절로 사라진다', async () => {
      const user = userEvent.setup()
      const state = { installed: false, installs: 0, installStatus: 200 }
      serveSetup(state)
      renderApp(appRoutes, '/sessions')

      const strip = screen.getByRole('region', { name: '알림' })
      expect(await within(strip).findByText('Claude Code 훅이 꺼져 있어요. 지금은 개미의 작업이 기록되지 않아요.')).toBeInTheDocument()

      await user.click(within(strip).getByRole('button', { name: '다시 설치' }))

      await waitFor(() => expect(within(strip).queryByText(/훅이 꺼져 있어요/)).not.toBeInTheDocument())
      expect(state.installs).toBe(1)
    })

    it('설치에 실패하면 터미널 명령을 안내한다', async () => {
      const user = userEvent.setup()
      serveSetup({ installed: false, installs: 0, installStatus: 500 })
      renderApp(appRoutes, '/sessions')

      const strip = screen.getByRole('region', { name: '알림' })
      await user.click(await within(strip).findByRole('button', { name: '다시 설치' }))

      expect(await within(strip).findByText(/ilgaemi install-hooks/)).toBeInTheDocument()
    })

    it('프로젝트가 아직 없으면 첫 실행 안내가 먼저라 경고 띠가 없다', async () => {
      serveSetup({ installed: false, installs: 0, installStatus: 200 }, 0)
      renderApp(appRoutes, '/sessions')
      await screen.findByRole('heading', { name: '세션' })
      expect(screen.queryByText(/훅이 꺼져 있어요/)).not.toBeInTheDocument()
    })

    it('훅이 켜져 있으면 경고 띠가 없다', async () => {
      serveSetup({ installed: true, installs: 0, installStatus: 200 })
      renderApp(appRoutes, '/sessions')
      await screen.findByRole('heading', { name: '세션' })
      expect(screen.queryByText(/훅이 꺼져 있어요/)).not.toBeInTheDocument()
    })

    it('첫 실행 화면에서는 같은 안내가 이미 있어 띠를 중복해서 띄우지 않는다', async () => {
      serveSetup({ installed: false, installs: 0, installStatus: 200 })
      renderApp(appRoutes, '/setup')
      await screen.findByRole('heading', { name: '일개미를 시작해요' })
      expect(screen.queryByText(/훅이 꺼져 있어요/)).not.toBeInTheDocument()
    })
  })
})
