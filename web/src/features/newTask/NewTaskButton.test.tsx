import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { createQueryClient } from '../../api/queryClient'
import { boardTask } from '../../test/board'
import { NewTaskButton } from './NewTaskButton'

interface Created {
  url: string
  body: unknown
}

interface Server {
  created: Created[]
}

function serve({ projects = ['ilgaemi'], failure }: { projects?: string[]; failure?: { status: number; detail: string } } = {}): Server {
  const server: Server = { created: [] }
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init?: RequestInit) => {
      if (url === '/api/projects') {
        return Promise.resolve(new Response(JSON.stringify(projects.map((id) => ({ id, total: 0, counts: {} })))))
      }
      if (init?.method === 'POST') {
        server.created.push({ url, body: JSON.parse(String(init.body)) })
        if (failure !== undefined) {
          return Promise.resolve(new Response(JSON.stringify(failure), { status: failure.status }))
        }
        return Promise.resolve(new Response(JSON.stringify({ task: boardTask({ id: 'T42' }) }), { status: 201 }))
      }
      const tasks = [
        boardTask({ id: 'T09', title: '훅 수신', role: '백엔드', state: '진행 중' }),
        boardTask({ id: 'T10', title: '보드 화면', role: '프런트', state: '할 일' }),
        boardTask({ id: 'T11', title: '끝난 일', role: '백엔드', state: '완료' }),
      ]
      return Promise.resolve(new Response(JSON.stringify({ projectId: 'ilgaemi', tasks, invalidDocuments: [] })))
    }),
  )
  return server
}

async function openDialog(projectId?: string) {
  const user = userEvent.setup()
  render(
    <QueryClientProvider client={createQueryClient()}>
      <MemoryRouter>
        <NewTaskButton {...(projectId === undefined ? {} : { projectId })} />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  await user.click(await screen.findByRole('button', { name: '+ 새 업무' }))
  return { user, dialog: screen.getByRole('dialog', { name: '새 업무' }) }
}

describe('새 업무', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    window.localStorage.clear()
  })

  it('한 줄만 쓰고 Enter를 누르면 만들어지고 출근 버튼이 있는 결과로 바뀐다', async () => {
    const server = serve()
    const { user, dialog } = await openDialog()
    const title = within(dialog).getByRole('textbox', { name: '무엇을 할까요?' })
    expect(title).toHaveFocus()
    expect(within(dialog).getByRole('button', { name: '만들기' })).toBeDisabled()
    expect(within(dialog).getByText('완료 기준이 없으면 개미가 제안하고 물어봐요.')).toBeInTheDocument()

    await user.type(title, '결제 응답이 느린 것 고치기{Enter}')

    expect(await within(dialog).findByText('T42를 만들었어요.')).toBeInTheDocument()
    expect(within(dialog).getByRole('button', { name: '출근시키기' })).toBeInTheDocument()
    expect(server.created).toEqual([{ url: '/api/projects/ilgaemi/tasks', body: { title: '결제 응답이 느린 것 고치기', deps: [] } }])
    await user.click(within(dialog).getByRole('button', { name: '닫기' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('설명·역할·먼저 끝낼 업무는 접어 둔 선택 입력이다', async () => {
    const server = serve()
    const { user, dialog } = await openDialog()
    const more = within(dialog).getByText('더 적기 (선택)').closest('details')
    expect(more).not.toHaveAttribute('open')

    await user.type(within(dialog).getByRole('textbox', { name: '무엇을 할까요?' }), '알림 개선')
    await user.click(within(dialog).getByText('더 적기 (선택)'))
    await user.type(within(dialog).getByRole('textbox', { name: '설명' }), '재발송이 없어요.')
    await user.type(within(dialog).getByRole('combobox', { name: '역할' }), '백엔드')
    const dependency = within(dialog).getByRole('combobox', { name: '먼저 끝낼 업무' })
    await within(dependency).findByRole('option', { name: 'T09 훅 수신' })
    expect(within(dependency).queryByRole('option', { name: 'T11 끝난 일' })).not.toBeInTheDocument()
    await user.selectOptions(dependency, 'T09')
    await user.selectOptions(dependency, 'T10')
    await user.click(within(dialog).getByRole('button', { name: 'T10 빼기' }))
    await user.click(within(dialog).getByRole('button', { name: '만들기' }))

    await within(dialog).findByText('T42를 만들었어요.')
    expect(server.created[0]?.body).toEqual({ title: '알림 개선', description: '재발송이 없어요.', role: '백엔드', deps: ['T09'] })
  })

  it('프로젝트가 둘 이상일 때만 고르고, 지금 프로젝트가 골라져 있다', async () => {
    const server = serve({ projects: ['ilgaemi', 'shop-api'] })
    const { user, dialog } = await openDialog('shop-api')
    const project = within(dialog).getByRole('combobox', { name: '프로젝트' })
    expect(project).toHaveValue('shop-api')

    await user.selectOptions(project, 'ilgaemi')
    await user.type(within(dialog).getByRole('textbox', { name: '무엇을 할까요?' }), '알림 개선{Enter}')

    await waitFor(() => expect(server.created[0]?.url).toBe('/api/projects/ilgaemi/tasks'))
  })

  it('프로젝트가 하나면 고르는 칸이 없다', async () => {
    serve()
    const { dialog } = await openDialog()

    expect(within(dialog).queryByRole('combobox', { name: '프로젝트' })).not.toBeInTheDocument()
  })

  it('실패하면 입력을 그대로 두고 이유를 보인다', async () => {
    serve({ failure: { status: 404, detail: '프로젝트 ilgaemi의 업무 폴더가 없어요' } })
    const { user, dialog } = await openDialog()
    const title = within(dialog).getByRole('textbox', { name: '무엇을 할까요?' })

    await user.type(title, '알림 개선{Enter}')

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('프로젝트 ilgaemi의 업무 폴더가 없어요')
    expect(title).toHaveValue('알림 개선')
  })

  it('Esc로 닫는다', async () => {
    serve()
    const { user } = await openDialog()

    await user.keyboard('{Escape}')

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
})
