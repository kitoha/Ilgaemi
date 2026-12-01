import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createQueryClient } from '../../api/queryClient'
import { CharacterDialog } from './CharacterDialog'
import type { RoleCharacter } from './roleCharacters'

const roles: RoleCharacter[] = [
  { projectId: 'ilgaemi', role: '검토', character: 'cat', chosen: false, pending: true },
  { projectId: 'ilgaemi', role: '문서', character: 'penguin', chosen: false, pending: true },
  { projectId: 'ilgaemi', role: '테스트', character: 'shiba', chosen: false, pending: true },
]

function stubServer(status = 200) {
  const fetchMock = vi.fn((_url: string, init?: RequestInit) => {
    if (init?.method === 'PUT') {
      return Promise.resolve(new Response(JSON.stringify({ options: [], roles: [] }), { status }))
    }
    return Promise.reject(new Error('not found'))
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function sentDecisions(fetchMock: ReturnType<typeof stubServer>) {
  const call = fetchMock.mock.calls.find(([, init]) => init?.method === 'PUT')
  return JSON.parse(String(call?.[1]?.body)) as { decisions: unknown[] }
}

function renderDialog(mode: 'new' | 'change', list: RoleCharacter[], onClose = vi.fn()) {
  render(
    <QueryClientProvider client={createQueryClient()}>
      <CharacterDialog mode={mode} roles={list} onClose={onClose} />
    </QueryClientProvider>,
  )
  return onClose
}

describe('캐릭터 고르기 모달', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('밀린 새 역할을 모달 하나에 모으고 고양이·펭귄·시바만 고를 수 있다', () => {
    renderDialog('new', roles)

    expect(screen.getByRole('dialog', { name: '새 역할 3개가 왔어요' })).toBeInTheDocument()
    const group = within(screen.getByRole('group', { name: '검토 캐릭터' }))
    expect(group.getAllByRole('button').map((button) => button.textContent)).toEqual(['고양이', '펭귄', '시바'])
    expect(screen.queryByText(/개미 캐릭터|ant/)).not.toBeInTheDocument()
  })

  it('고른 것은 그대로, 고르지 않은 것은 기본 캐릭터로 두고 저장한다', async () => {
    const fetchMock = stubServer()
    const user = userEvent.setup()
    const onClose = renderDialog('new', roles)

    await user.click(within(screen.getByRole('group', { name: '문서 캐릭터' })).getByRole('button', { name: '시바' }))
    await user.click(screen.getByRole('button', { name: '저장' }))

    await waitFor(() => {
      expect(onClose).toHaveBeenCalled()
    })
    expect(sentDecisions(fetchMock).decisions).toEqual([
      { projectId: 'ilgaemi', role: '검토', character: null },
      { projectId: 'ilgaemi', role: '문서', character: 'shiba' },
      { projectId: 'ilgaemi', role: '테스트', character: null },
    ])
  })

  it('나중에를 누르면 고른 것과 상관없이 모두 기본 캐릭터로 두고 다시 묻지 않게 알린다', async () => {
    const fetchMock = stubServer()
    const user = userEvent.setup()
    const onClose = renderDialog('new', roles)

    await user.click(within(screen.getByRole('group', { name: '문서 캐릭터' })).getByRole('button', { name: '시바' }))
    await user.click(screen.getByRole('button', { name: '나중에' }))

    await waitFor(() => {
      expect(onClose).toHaveBeenCalled()
    })
    expect(sentDecisions(fetchMock).decisions).toEqual(roles.map((role) => ({ projectId: 'ilgaemi', role: role.role, character: null })))
  })

  it('Esc로 닫아도 다시 묻지 않게 알린다', async () => {
    const fetchMock = stubServer()
    const user = userEvent.setup()
    renderDialog('new', roles)

    await user.keyboard('{Escape}')

    await waitFor(() => {
      expect(sentDecisions(fetchMock).decisions).toHaveLength(3)
    })
  })

  it('저장하지 못하면 이유를 보이고 모달을 닫지 않는다', async () => {
    stubServer(400)
    const user = userEvent.setup()
    const onClose = renderDialog('new', roles)

    await user.click(screen.getByRole('button', { name: '저장' }))

    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(onClose).not.toHaveBeenCalled()
  })

  it('이미 정한 역할을 바꿀 때 취소는 아무것도 보내지 않는다', async () => {
    const fetchMock = stubServer()
    const user = userEvent.setup()
    const chosen: RoleCharacter = { projectId: 'ilgaemi', role: '검토', character: 'penguin', chosen: true, pending: false }
    const onClose = renderDialog('change', [chosen])

    expect(screen.getByRole('dialog', { name: '검토 캐릭터 바꾸기' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '취소' }))

    expect(onClose).toHaveBeenCalled()
    expect(fetchMock.mock.calls.some(([, init]) => init?.method === 'PUT')).toBe(false)
  })

  it('이미 정한 역할은 다른 것을 고르지 않고 저장해도 고른 캐릭터를 지키고, 바꾸면 바뀐다', async () => {
    const fetchMock = stubServer()
    const user = userEvent.setup()
    const chosen: RoleCharacter = { projectId: 'ilgaemi', role: '검토', character: 'penguin', chosen: true, pending: false }
    renderDialog('change', [chosen])

    await user.click(screen.getByRole('button', { name: '저장' }))
    await waitFor(() => {
      expect(sentDecisions(fetchMock).decisions).toEqual([{ projectId: 'ilgaemi', role: '검토', character: 'penguin' }])
    })
  })
})
