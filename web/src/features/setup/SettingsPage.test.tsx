import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { demoProject, setupReport } from '../../test/setupReport'
import { renderSetupAt } from '../../test/renderSetup'
import { projectFolder, sent, serveSetup } from '../../test/setupBackend'

const other = { ...demoProject, name: 'api', root: '/work/api', vault: '/work/api/ilgaemi', verify: { fast: [], full: [] } }

function serveSettings(projects = [demoProject]) {
  return serveSetup({
    report: setupReport({ projects, installed: true }),
    folders: { '/work/demo': projectFolder('/work/demo'), '/work/new': projectFolder('/work/new') },
  })
}

describe('설정 화면', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('네 항목을 접은 채 지금 값으로 보여준다', async () => {
    serveSettings()
    renderSetupAt('/settings')

    expect(await screen.findByRole('heading', { name: '설정', level: 1 })).toBeInTheDocument()
    expect(screen.getAllByRole('heading', { level: 2 })).toHaveLength(4)
    expect(screen.getByText('/work/demo')).toBeInTheDocument()
    expect(screen.getByText('/home/me/ilgaemi/demo')).toBeInTheDocument()
    expect(screen.getByText('pnpm test')).toBeInTheDocument()
    expect(screen.getByText('기록 · 안전장치 · 퇴근 관문')).toBeInTheDocument()
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument()
    expect(screen.queryByRole('combobox')).not.toBeInTheDocument()
  })

  it('검사 명령만 바꿔 저장하면 다른 값은 그대로 보낸다', async () => {
    const user = userEvent.setup()
    const backend = serveSettings()
    renderSetupAt('/settings')

    await user.click(await screen.findByRole('button', { name: '검사 명령 바꾸기' }))
    const fast = await screen.findByRole('textbox', { name: '빠른 검사' })
    await user.clear(fast)
    await user.type(fast, 'pnpm lint')
    await user.click(screen.getByRole('button', { name: '저장' }))

    await waitFor(() => expect(screen.queryByRole('textbox')).not.toBeInTheDocument())
    expect(sent(backend, 'PUT', '/api/projects/demo')).toEqual([
      {
        root: '/work/demo',
        vault: '/home/me/ilgaemi/demo',
        verify: { fast: ['pnpm', 'lint'], full: ['pnpm', 'build'] },
        excludeFromGit: false,
      },
    ])
    expect(screen.getByText('pnpm lint')).toBeInTheDocument()
  })

  it('프로젝트가 여럿이면 골라서 바꾼다', async () => {
    const user = userEvent.setup()
    const backend = serveSettings([demoProject, other])
    renderSetupAt('/settings')

    await user.selectOptions(await screen.findByRole('combobox', { name: '프로젝트' }), 'api')
    expect(screen.getByText('검사 없이 올라와요.')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '문서 위치 바꾸기' }))
    expect(screen.getByRole('radio', { name: /프로젝트 안/ })).toBeChecked()
    expect(screen.getByText('폴더를 바꿔도 지금 있는 문서는 옮기지 않아요.')).toBeInTheDocument()
    await user.click(screen.getByRole('radio', { name: /프로젝트 밖/ }))
    await user.click(screen.getByRole('button', { name: '저장' }))

    await waitFor(() => expect(sent(backend, 'PUT', '/api/projects/api')).toEqual([{ root: '/work/api', vault: '~/ilgaemi/api', excludeFromGit: false }]))
  })

  it('훅 묶음을 다시 고를 수 있다', async () => {
    const user = userEvent.setup()
    const backend = serveSettings()
    renderSetupAt('/settings')

    await user.click(await screen.findByRole('button', { name: '훅 고르기 바꾸기' }))
    await user.click(screen.getByRole('checkbox', { name: '안전장치' }))
    await user.click(screen.getByRole('button', { name: '설치' }))

    expect(await screen.findByText('기록 · 퇴근 관문')).toBeInTheDocument()
    expect(sent(backend, 'POST', '/api/admin/install-hooks')).toEqual([{ bundles: ['record', 'gate'] }])
  })

  it('프로젝트를 더하면 처음 단계부터 받고 방향 질문까지 묻는다', async () => {
    const user = userEvent.setup()
    const backend = serveSettings()
    renderSetupAt('/settings')

    await user.click(await screen.findByRole('button', { name: '프로젝트 더하기' }))
    await user.type(await screen.findByRole('textbox', { name: '또는 경로 붙여넣기' }), '/work/new')
    await user.click(screen.getByRole('button', { name: '다음' }))
    await user.click(await screen.findByRole('button', { name: '다음' }))
    await user.click(await screen.findByRole('button', { name: '이대로 쓰기' }))

    expect(await screen.findByRole('textbox', { name: '무엇을 만드나요?' })).toBeInTheDocument()
    expect(sent(backend, 'POST', '/api/projects')).toEqual([expect.objectContaining({ name: 'new', root: '/work/new', vault: '~/ilgaemi/new' })])
    const selector = screen.getByRole('combobox', { name: '프로젝트' })
    expect(selector).toHaveValue('new')
    expect(within(selector).getAllByRole('option')).toHaveLength(2)
  })
})
