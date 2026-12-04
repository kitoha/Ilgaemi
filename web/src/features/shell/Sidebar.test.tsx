import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { Sidebar } from './Sidebar'

function renderSidebar(path: string, props: Partial<Parameters<typeof Sidebar>[0]> = {}) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Sidebar projectId="ilgaemi" counts={{}} connection="open" {...props} />
    </MemoryRouter>,
  )
}

describe('사이드바', () => {
  it('메뉴 여섯을 순서대로 보여주고 지금 위치를 강조한다', () => {
    renderSidebar('/sessions')

    const labels = screen.getAllByRole('link').map((link) => link.textContent)
    expect(labels).toEqual(['오늘 볼 것', '세션', '업무', '기록', '오피스', '설정'])
    expect(screen.getByRole('link', { name: '세션' })).toHaveAttribute('aria-current', 'page')
    expect(screen.getByRole('link', { name: '오늘 볼 것' })).not.toHaveAttribute('aria-current')
  })

  it('업무 상세에서는 업무 메뉴를, 기록 화면에서는 기록 메뉴를 강조한다', () => {
    const { unmount } = renderSidebar('/projects/ilgaemi/tasks/T09')
    expect(screen.getByRole('link', { name: '업무' })).toHaveAttribute('aria-current', 'page')
    unmount()

    renderSidebar('/projects/ilgaemi/history')
    expect(screen.getByRole('link', { name: '기록' })).toHaveAttribute('aria-current', 'page')
  })

  it('업무와 기록은 현재 프로젝트의 화면으로 연결한다', () => {
    renderSidebar('/', { projectId: 'my project' })

    expect(screen.getByRole('link', { name: '업무' })).toHaveAttribute('href', '/projects/my%20project/board')
    expect(screen.getByRole('link', { name: '기록' })).toHaveAttribute('href', '/projects/my%20project/history')
  })

  it('프로젝트를 모르면 업무와 기록을 누를 수 없게 둔다', () => {
    renderSidebar('/', { projectId: null })

    expect(screen.queryByRole('link', { name: '업무' })).not.toBeInTheDocument()
    expect(screen.getByText('업무').closest('[aria-disabled="true"]')).not.toBeNull()
  })

  it('개수가 있는 메뉴에만 개수를 보여준다', () => {
    renderSidebar('/', { counts: { today: 4, tasks: 47 } })

    expect(screen.getByRole('link', { name: /^오늘 볼 것\s*4$/ })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /^업무\s*47$/ })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '세션' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '기록' })).toBeInTheDocument()
  })

  it.each([
    ['open', '연결됨'],
    ['reconnecting', '다시 연결 중'],
    ['connecting', '연결 대기 중'],
    ['idle', '연결 대기 중'],
    ['paused', '연결 대기 중'],
  ] as const)('연결 상태 %s를 "%s"로 보여준다', (connection, label) => {
    renderSidebar('/', { connection })

    expect(screen.getByRole('status')).toHaveTextContent(label)
  })

  it('디렉터 이름은 있을 때만 보여준다', () => {
    const { unmount } = renderSidebar('/')
    expect(screen.queryByText('디렉터')).not.toBeInTheDocument()
    unmount()

    renderSidebar('/', { directorName: 'kitoha' })
    expect(screen.getByText('kitoha')).toBeInTheDocument()
    expect(screen.getByText('디렉터')).toBeInTheDocument()
  })
})
