import { render, screen } from '@testing-library/react'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { appRoutes } from './routes'

describe('앱 셸', () => {
  it('홈 화면에 빈 상태 문장을 보여준다', () => {
    const router = createMemoryRouter(appRoutes, { initialEntries: ['/'] })

    render(<RouterProvider router={router} />)

    expect(screen.getByRole('navigation', { name: '주요 메뉴' })).toBeInTheDocument()
    expect(screen.getByText('지금 볼 것이 없어요.')).toBeInTheDocument()
  })
})
