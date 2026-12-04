import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { StartButton } from './StartButton'

describe('출근 버튼', () => {
  it('누르면 출근 명령을 복사하고 붙여넣으라고 알려 준다', async () => {
    const user = userEvent.setup()
    render(<StartButton taskId="T42" />)

    await user.click(screen.getByRole('button', { name: '출근시키기' }))

    expect(await window.navigator.clipboard.readText()).toBe('ilgaemi start T42')
    expect(screen.getByRole('status')).toHaveTextContent('명령을 복사했어요. 터미널에 붙여넣으면 개미가 출근해요.')
  })

  it('복사가 안 되면 명령을 글자로 보여 준다', async () => {
    const user = userEvent.setup()
    vi.spyOn(window.navigator.clipboard, 'writeText').mockRejectedValue(new Error('denied'))
    render(<StartButton taskId="T42" />)

    await user.click(screen.getByRole('button', { name: '출근시키기' }))

    expect(screen.getByRole('status')).toHaveTextContent('직접 복사해 주세요.')
    expect(screen.getByText('ilgaemi start T42')).toBeInTheDocument()
  })
})
