import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { BannerProvider, useShellBanner, type Banner } from './banners'
import { BannerStrip } from './BannerStrip'

function Source({ banner }: { banner: Banner | null }) {
  useShellBanner(banner)
  return null
}

function Harness({ initial }: { initial: Array<Banner | null> }) {
  const [banners, setBanners] = useState(initial)
  return (
    <BannerProvider>
      <BannerStrip />
      {banners.map((banner, index) => (
        <Source key={index} banner={banner} />
      ))}
      <button type="button" onClick={() => setBanners(banners.map(() => null))}>
        원인 해결
      </button>
      <button type="button" onClick={() => setBanners(initial)}>
        원인 다시 생김
      </button>
    </BannerProvider>
  )
}

const hooksOff: Banner = { id: 'hooks-off', tone: 'danger', message: '훅이 꺼져 있어요.', action: { label: '다시 설치', onAction: () => {} } }
const diskFull: Banner = { id: 'disk-full', tone: 'warn', message: '저장 공간이 부족해요.' }
const dbCreated: Banner = { id: 'db-created', tone: 'info', message: '기록 DB를 새로 만들었어요.' }

describe('경고 띠', () => {
  it('여러 개를 심각한 순서로 쌓는다', () => {
    render(<Harness initial={[dbCreated, diskFull, hooksOff]} />)

    const messages = within(screen.getByRole('region', { name: '알림' })).getAllByText(/./, { selector: 'p' }).map((node) => node.textContent)
    expect(messages).toEqual(['훅이 꺼져 있어요.', '저장 공간이 부족해요.', '기록 DB를 새로 만들었어요.'])
  })

  it('원인이 풀리면 저절로 사라지고 다시 생기면 다시 보인다', async () => {
    const user = userEvent.setup()
    render(<Harness initial={[hooksOff, diskFull]} />)

    await user.click(screen.getByRole('button', { name: '원인 해결' }))
    expect(screen.queryByText('훅이 꺼져 있어요.')).not.toBeInTheDocument()
    expect(screen.queryByText('저장 공간이 부족해요.')).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '원인 다시 생김' }))
    expect(screen.getByText('훅이 꺼져 있어요.')).toBeInTheDocument()
  })

  it('닫으면 그 띠만 숨기고, 원인이 풀렸다 다시 생기면 다시 보인다', async () => {
    const user = userEvent.setup()
    render(<Harness initial={[hooksOff, diskFull]} />)

    const [firstClose] = screen.getAllByRole('button', { name: '알림 닫기' })
    if (!firstClose) {
      throw new Error('닫기 버튼이 없어요')
    }
    await user.click(firstClose)
    expect(screen.queryByText('훅이 꺼져 있어요.')).not.toBeInTheDocument()
    expect(screen.getByText('저장 공간이 부족해요.')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '원인 해결' }))
    await user.click(screen.getByRole('button', { name: '원인 다시 생김' }))
    expect(screen.getByText('훅이 꺼져 있어요.')).toBeInTheDocument()
  })

  it('문구가 바뀌어 다시 등록돼도 닫은 띠는 되살아나지 않는다', async () => {
    const user = userEvent.setup()
    function Rewording() {
      const [message, setMessage] = useState('저장 공간이 부족해요.')
      return (
        <BannerProvider>
          <BannerStrip />
          <Source banner={{ id: 'disk-full', tone: 'warn', message }} />
          <button type="button" onClick={() => setMessage('저장 공간이 아주 부족해요.')}>
            문구 바꾸기
          </button>
        </BannerProvider>
      )
    }
    render(<Rewording />)

    await user.click(screen.getByRole('button', { name: '알림 닫기' }))
    await user.click(screen.getByRole('button', { name: '문구 바꾸기' }))

    expect(screen.queryByText('저장 공간이 아주 부족해요.')).not.toBeInTheDocument()
    expect(screen.queryByText('저장 공간이 부족해요.')).not.toBeInTheDocument()
  })

  it('문구가 바뀌면 열려 있는 띠에는 새 문구가 보인다', async () => {
    const user = userEvent.setup()
    function Rewording() {
      const [message, setMessage] = useState('저장 공간이 부족해요.')
      return (
        <BannerProvider>
          <BannerStrip />
          <Source banner={{ id: 'disk-full', tone: 'warn', message }} />
          <button type="button" onClick={() => setMessage('저장 공간이 아주 부족해요.')}>
            문구 바꾸기
          </button>
        </BannerProvider>
      )
    }
    render(<Rewording />)

    await user.click(screen.getByRole('button', { name: '문구 바꾸기' }))

    expect(screen.getByText('저장 공간이 아주 부족해요.')).toBeInTheDocument()
    expect(screen.queryByText('저장 공간이 부족해요.')).not.toBeInTheDocument()
  })

  it('행동 버튼을 누르면 등록한 함수를 부른다', async () => {
    const user = userEvent.setup()
    const onAction = vi.fn()
    render(<Harness initial={[{ ...hooksOff, action: { label: '다시 설치', onAction } }]} />)

    await user.click(screen.getByRole('button', { name: '다시 설치' }))
    expect(onAction).toHaveBeenCalledTimes(1)
  })

  it('닫을 수 없는 띠에는 닫기 버튼이 없다', () => {
    render(<Harness initial={[{ ...diskFull, dismissible: false }]} />)

    expect(screen.queryByRole('button', { name: '알림 닫기' })).not.toBeInTheDocument()
  })

  it('띠가 없어도 알림 영역은 남아 있다', () => {
    render(<Harness initial={[]} />)

    expect(screen.getByRole('region', { name: '알림' })).toBeInTheDocument()
  })
})
