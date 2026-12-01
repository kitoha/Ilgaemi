import { QueryClientProvider, type QueryClient } from '@tanstack/react-query'
import { act, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import { queryKeys } from '../../api/queries'
import { SessionsPage } from './SessionsPage'
import type { SessionSummary } from './types'

function session(overrides: Partial<SessionSummary>): SessionSummary {
  const now = Date.now()
  return {
    id: 'a90f3c11-0000',
    projectId: 'ilgaemi',
    state: 'active',
    taskId: 'T31',
    taskTitle: 'ProcessRunner',
    role: '백엔드',
    branch: 'ilgaemi/T31',
    startedAt: new Date(now - 64 * 60_000).toISOString(),
    lastEventAt: new Date(now - 12_000).toISOString(),
    endedAt: null,
    elapsedMillis: 64 * 60_000,
    lastTool: { tool: 'Edit', target: 'server/ProcessRunner.kt', at: new Date(now - 12_000).toISOString() },
    filesEditedWithoutTask: 0,
    ...overrides,
  }
}

function respondWith(sessions: SessionSummary[]) {
  vi.stubGlobal(
    'fetch',
    vi.fn(() => Promise.resolve(new Response(JSON.stringify({ sessions }), { status: 200 }))),
  )
}

function renderPage(): QueryClient {
  const queryClient = createQueryClient()
  render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <SessionsPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return queryClient
}

describe('세션 목록 화면', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('불러오는 동안 안내를 보여준다', () => {
    vi.stubGlobal('fetch', vi.fn(() => new Promise(() => {})))

    renderPage()

    expect(screen.getByRole('status')).toHaveTextContent('세션을 불러오는 중이에요.')
  })

  it('세션이 없으면 시작하는 방법을 알려준다', async () => {
    respondWith([])

    renderPage()

    expect(await screen.findByText(/연결된 세션이 없어요/)).toBeInTheDocument()
    expect(screen.getByText('ilgaemi start <업무ID>')).toBeInTheDocument()
  })

  it('서버 오류를 알려준다', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve(new Response('{"detail":"데몬 오류"}', { status: 400, headers: { 'Content-Type': 'application/json' } }))),
    )

    renderPage()

    expect(await screen.findByRole('alert')).toHaveTextContent('데몬 오류')
  })

  it('세션 줄의 동그라미 자리에 그 역할의 캐릭터 얼굴을 보여준다', async () => {
    const sessions = [session({ id: 'w1', role: '백엔드' }), session({ id: 'w2', role: '프런트', taskId: 'T14' }), session({ id: 'e1', state: 'ended', role: '문서', endedAt: new Date().toISOString() })]
    const roles = [
      { projectId: 'ilgaemi', role: '백엔드', character: 'shiba', chosen: true, pending: false },
      { projectId: 'ilgaemi', role: '프런트', character: 'penguin', chosen: false, pending: false },
      { projectId: 'ilgaemi', role: '문서', character: 'cat', chosen: false, pending: false },
    ]
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string) =>
        Promise.resolve(new Response(JSON.stringify(url.includes('role-characters') ? { options: [], roles } : { sessions }), { status: 200 })),
      ),
    )

    renderPage()

    const working = await screen.findByRole('region', { name: '일하는 중' })
    await waitFor(() => {
      expect(working.querySelectorAll('[data-character]')).toHaveLength(2)
    })
    expect(working.querySelector('[data-character="shiba"]')).not.toBeNull()
    expect(working.querySelector('[data-character="penguin"]')).not.toBeNull()
    const ended = screen.getByRole('region', { name: '오늘 끝남' })
    expect(ended.querySelector('[data-character="cat"]')).not.toBeNull()
  })

  it('세 묶음과 개수, 합계 요약을 보여준다', async () => {
    respondWith([
      session({ id: 'w1' }),
      session({ id: 'w2', role: '프런트', taskId: 'T14', taskTitle: 'Vite·React·TS 뼈대' }),
      session({ id: 'c81d0e00', taskId: null, taskTitle: null, role: null, branch: 'main', filesEditedWithoutTask: 4 }),
      session({ id: 'e1', state: 'ended', taskId: 'T09', taskTitle: '/hooks/{event} 수신', endedAt: new Date().toISOString(), elapsedMillis: 3_600_000 }),
    ])

    renderPage()

    const working = await screen.findByRole('region', { name: '일하는 중' })
    expect(within(working).getAllByRole('listitem')).toHaveLength(2)
    expect(within(working).getByText('2개')).toBeInTheDocument()
    const attention = screen.getByRole('region', { name: '확인이 필요한 세션' })
    expect(within(attention).getAllByRole('listitem')).toHaveLength(1)
    expect(within(attention).getByText('1건')).toBeInTheDocument()
    const ended = screen.getByRole('region', { name: '오늘 끝남' })
    expect(within(ended).getAllByRole('listitem')).toHaveLength(1)
    expect(screen.getByText('일하는 중 2 · 확인이 필요한 세션 1 · 오늘 끝남 1')).toBeInTheDocument()
  })

  it('일하는 세션마다 개미, 업무, 브랜치, 경과 시간, 마지막 도구 활동을 한 줄로 보여준다', async () => {
    respondWith([session({})])

    renderPage()

    const row = (await screen.findByRole('region', { name: '일하는 중' })).querySelector('li') as HTMLElement
    expect(within(row).getByText('백엔드 개미')).toBeInTheDocument()
    expect(within(row).getByText('T31')).toBeInTheDocument()
    expect(within(row).getByText('ProcessRunner')).toBeInTheDocument()
    expect(within(row).getByText('ilgaemi/T31')).toBeInTheDocument()
    expect(within(row).getByText('1시간 4분')).toBeInTheDocument()
    expect(row).toHaveTextContent('Edit · server/ProcessRunner.kt · 12초 전')
    expect(within(row).getByRole('link')).toHaveAttribute('href', '/projects/ilgaemi/tasks/T31')
  })

  it('도구를 아직 안 쓴 세션과 역할이 없는 세션도 깨지지 않는다', async () => {
    respondWith([session({ lastTool: null, role: null, taskId: null, taskTitle: null })])

    renderPage()

    const row = (await screen.findByRole('region', { name: '일하는 중' })).querySelector('li') as HTMLElement
    expect(within(row).getByText('미배정')).toBeInTheDocument()
    expect(within(row).getByText('업무 연결 없음')).toBeInTheDocument()
    expect(row).toHaveTextContent('아직 도구를 쓰지 않았어요')
    expect(within(row).queryByRole('link')).not.toBeInTheDocument()
  })

  it('업무 없이 파일을 고친 세션을 확인이 필요한 세션에 파일 수와 함께 보여준다', async () => {
    respondWith([
      session({ id: 'c81d0e00-1', taskId: null, taskTitle: null, role: null, branch: 'main', filesEditedWithoutTask: 4 }),
    ])

    renderPage()

    const attention = await screen.findByRole('region', { name: '확인이 필요한 세션' })
    expect(within(attention).getByText('업무 없이 파일 4개를 고쳤어요')).toBeInTheDocument()
    expect(within(attention).getByText('업무 연결 없음')).toBeInTheDocument()
    expect(within(attention).getByText('c81d0e')).toBeInTheDocument()
    expect(within(attention).getByText('main')).toBeInTheDocument()
    expect(screen.queryByRole('region', { name: '일하는 중' })).not.toBeInTheDocument()
  })

  it('끝난 세션은 끝난 시각과 일한 시간을 보여준다', async () => {
    respondWith([
      session({ state: 'ended', endedAt: new Date().toISOString(), elapsedMillis: 38 * 60_000, lastTool: null }),
    ])

    renderPage()

    const ended = await screen.findByRole('region', { name: '오늘 끝남' })
    expect(ended).toHaveTextContent('퇴근 · 38분 일했어요')
  })

  it('세션 알림으로 목록을 다시 읽으면 새로고침 없이 나타나고 사라진다', async () => {
    respondWith([session({ id: 'first', taskId: 'T31' })])
    const queryClient = renderPage()
    expect(await screen.findByText('T31')).toBeInTheDocument()

    respondWith([session({ id: 'second', taskId: 'T14', taskTitle: 'Vite·React·TS 뼈대', role: '프런트' })])
    await act(async () => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.sessions() })
    })

    expect(await screen.findByText('T14')).toBeInTheDocument()
    expect(screen.queryByText('T31')).not.toBeInTheDocument()

    respondWith([session({ id: 'second', state: 'ended', taskId: 'T14', endedAt: new Date().toISOString(), elapsedMillis: 60_000 })])
    await act(async () => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.sessions() })
    })

    await waitFor(() => {
      expect(screen.queryByRole('region', { name: '일하는 중' })).not.toBeInTheDocument()
    })
    expect(screen.getByRole('region', { name: '오늘 끝남' })).toBeInTheDocument()
  })
})
