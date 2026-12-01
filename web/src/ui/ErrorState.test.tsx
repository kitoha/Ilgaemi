import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { ErrorState } from './ErrorState'

describe('오류 안내', () => {
  it('무슨 일인지와 다시 불러오기 버튼을 보이고 누르면 다시 시도한다', async () => {
    const user = userEvent.setup()
    const onRetry = vi.fn()
    render(<ErrorState title="불러오지 못했어요" message="데몬이 켜져 있는지 확인해 주세요." onRetry={onRetry} />)

    expect(screen.getByRole('alert')).toHaveTextContent('불러오지 못했어요')
    expect(screen.getByRole('alert')).toHaveTextContent('데몬이 켜져 있는지 확인해 주세요.')
    await user.click(screen.getByRole('button', { name: '다시 불러오기' }))
    expect(onRetry).toHaveBeenCalledTimes(1)
  })

  it('다시 시도할 수 없는 오류는 버튼 없이 넘겨받은 행동만 보인다', () => {
    render(
      <ErrorState title="찾을 수 없어요" message="설정을 확인해 주세요.">
        <a href="/">돌아가기</a>
      </ErrorState>,
    )

    expect(screen.queryByRole('button', { name: '다시 불러오기' })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: '돌아가기' })).toBeInTheDocument()
  })
})
