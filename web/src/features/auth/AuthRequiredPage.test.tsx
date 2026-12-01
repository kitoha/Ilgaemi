import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { appRoutes } from '../../routes'

describe('인증 필요 화면', () => {
  it('사이드바 없이 전체 화면으로 다시 여는 방법을 안내한다', () => {
    render(<RouterProvider router={createMemoryRouter(appRoutes, { initialEntries: ['/auth-required'] })} />)

    expect(screen.getByRole('heading', { name: '다시 열어 주세요' })).toBeInTheDocument()
    expect(screen.getByText(/터미널에서 열어야 해요/)).toBeInTheDocument()
    expect(screen.queryByRole('navigation', { name: '주요 메뉴' })).not.toBeInTheDocument()
  })

  it('복사 버튼이 ilgaemi open을 클립보드에 넣고 복사했다고 알린다', async () => {
    const user = userEvent.setup()
    render(<RouterProvider router={createMemoryRouter(appRoutes, { initialEntries: ['/auth-required'] })} />)

    await user.click(screen.getByRole('button', { name: '복사' }))

    expect(await navigator.clipboard.readText()).toBe('ilgaemi open')
    expect(screen.getByRole('button', { name: '복사했어요' })).toBeInTheDocument()
  })
})
