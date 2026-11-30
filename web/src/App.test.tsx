import { render, screen } from '@testing-library/react'
import { QueryClientProvider } from '@tanstack/react-query'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { createQueryClient } from './api/queryClient'
import { appRoutes } from './routes'

describe('앱 셸', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('홈 화면에 빈 상태 문장을 보여준다', () => {
    const router = createMemoryRouter(appRoutes, { initialEntries: ['/'] })

    class IdleEventSource {
      readyState = 0
      onopen = null
      onerror = null
      addEventListener() {}
      close() {}
    }
    vi.stubGlobal('EventSource', IdleEventSource)

    render(
      <QueryClientProvider client={createQueryClient()}>
        <RouterProvider router={router} />
      </QueryClientProvider>,
    )

    expect(screen.getByRole('navigation', { name: '주요 메뉴' })).toBeInTheDocument()
    expect(screen.getByText('지금 볼 것이 없어요.')).toBeInTheDocument()
  })
})
