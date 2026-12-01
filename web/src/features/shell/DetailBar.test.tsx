import { render, screen } from '@testing-library/react'
import { createMemoryRouter, Link, RouterProvider } from 'react-router'
import userEvent from '@testing-library/user-event'
import { DetailBar } from './DetailBar'
import { originState, readOrigin } from './origin'

function renderDetail(entries: Array<string | { pathname: string; state: unknown }>) {
  const router = createMemoryRouter(
    [
      { path: '/', element: <Link to="/projects/ilgaemi/tasks/T09" state={originState('오늘 볼 것', '/')}>열기</Link> },
      { path: '/projects/:projectId/board', element: <p>보드 화면</p> },
      { path: '/projects/:projectId/tasks/:taskId', element: <DetailBar projectId="ilgaemi" taskId="T09" /> },
    ],
    { initialEntries: entries },
  )
  render(<RouterProvider router={router} />)
  return router
}

describe('상세 화면 뒤로가기와 브레드크럼', () => {
  it('들어온 화면 이름을 뒤로가기에 보이고 그 화면으로 돌아간다', async () => {
    const user = userEvent.setup()
    renderDetail(['/'])

    await user.click(screen.getByRole('link', { name: '열기' }))
    const back = screen.getByRole('link', { name: '오늘 볼 것' })
    expect(back).toHaveAttribute('href', '/')
  })

  it('주소로 바로 들어왔으면 업무 보드로 돌아간다', async () => {
    const user = userEvent.setup()
    const router = renderDetail(['/projects/ilgaemi/tasks/T09'])

    const [back] = screen.getAllByRole('link', { name: '업무' })
    if (!back) {
      throw new Error('뒤로가기가 없어요')
    }
    expect(back).toHaveAttribute('href', '/projects/ilgaemi/board')
    await user.click(back)
    expect(router.state.location.pathname).toBe('/projects/ilgaemi/board')
    expect(screen.getByText('보드 화면')).toBeInTheDocument()
  })

  it('브레드크럼에 업무 / 업무 ID를 보이고 지금 위치를 표시한다', () => {
    renderDetail(['/projects/ilgaemi/tasks/T09'])

    const crumbs = screen.getByRole('navigation', { name: '브레드크럼' })
    expect(crumbs).toHaveTextContent('업무/T09')
    expect(screen.getByText('T09')).toHaveAttribute('aria-current', 'page')
  })

  it('잘못된 들어온 화면 정보는 무시한다', () => {
    expect(readOrigin({ origin: { label: '밖', to: 'https://example.com' } })).toBeNull()
    expect(readOrigin({ origin: { label: 3, to: '/' } })).toBeNull()
    expect(readOrigin(null)).toBeNull()
    expect(readOrigin({ origin: { label: '밖', to: '//evil.example/path' } })).toBeNull()
    expect(readOrigin({ origin: { label: '밖', to: '/\\evil.example' } })).toBeNull()
    expect(readOrigin(originState('기록', '/projects/a/history'))).toEqual({ label: '기록', to: '/projects/a/history' })
  })
})
