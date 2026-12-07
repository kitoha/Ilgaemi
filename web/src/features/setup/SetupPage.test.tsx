import { screen, waitFor, within } from '@testing-library/react'
import userEvent, { type UserEvent } from '@testing-library/user-event'
import { demoProject, setupReport } from '../../test/setupReport'
import { renderSetupAt } from '../../test/renderSetup'
import { projectFolder, sent, serveSetup } from '../../test/setupBackend'

const step = (title: string) => screen.getByRole('heading', { name: title, level: 2 }).closest('li') as HTMLElement

async function pickProject(user: UserEvent) {
  await user.click(await screen.findByRole('radio', { name: /demo/ }))
  await user.click(screen.getByRole('button', { name: '다음' }))
}

async function registerWithDefaults(user: UserEvent) {
  await pickProject(user)
  await user.click(await screen.findByRole('button', { name: '다음' }))
  await user.click(await screen.findByRole('button', { name: '이대로 쓰기' }))
}

describe('첫 실행 화면', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('다섯 단계를 보이고 지금 할 단계만 펼친다', async () => {
    serveSetup()
    renderSetupAt('/setup')

    expect(await screen.findByRole('heading', { name: '일개미를 시작해요' })).toBeInTheDocument()
    expect(screen.getAllByRole('heading', { level: 2 }).map((heading) => heading.textContent)).toEqual([
      '프로젝트 고르기',
      '문서 위치',
      '검사 명령',
      '훅 고르기',
      '방향 문서 초안',
    ])
    expect(step('프로젝트 고르기')).toHaveAttribute('aria-current', 'step')
    expect(within(step('프로젝트 고르기')).getByText('지금 할 일')).toBeInTheDocument()
    expect(await screen.findByRole('radio', { name: /demo/ })).not.toBeChecked()
    expect(screen.getAllByRole('textbox')).toHaveLength(1)
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument()
  })

  it('고르기만 해서 등록하고 훅을 설치한 뒤 방향 질문에 답한다', async () => {
    const user = userEvent.setup()
    const backend = serveSetup()
    const router = renderSetupAt('/setup')

    await pickProject(user)
    expect(await screen.findByRole('radio', { name: /프로젝트 밖.*~\/ilgaemi\/demo/ })).toBeChecked()
    await user.click(screen.getByRole('button', { name: '다음' }))

    expect(await screen.findByRole('textbox', { name: '빠른 검사' })).toHaveValue('pnpm test')
    expect(screen.getByRole('textbox', { name: '전체 검사' })).toHaveValue('pnpm build')
    expect(sent(backend, 'POST', '/api/projects')).toHaveLength(0)
    await user.click(screen.getByRole('button', { name: '이대로 쓰기' }))

    const record = await screen.findByRole('checkbox', { name: /^기록/ })
    expect(record).toBeChecked()
    expect(record).toBeDisabled()
    expect(sent(backend, 'POST', '/api/projects')).toEqual([
      {
        name: 'demo',
        root: '/work/demo',
        vault: '~/ilgaemi/demo',
        verify: { fast: ['pnpm', 'test'], full: ['pnpm', 'build'] },
        excludeFromGit: false,
      },
    ])
    expect(screen.getByText('끄면: 막지 못하고 기록만 남아요')).toBeInTheDocument()

    await user.click(screen.getByRole('checkbox', { name: '퇴근 관문' }))
    await user.click(screen.getByRole('button', { name: /더할 내용 보기/ }))
    expect(await screen.findByLabelText('더할 내용')).toHaveTextContent('{"hooks":{}}')
    expect(sent(backend, 'POST', '/api/admin/install-hooks')).toHaveLength(0)
    await user.click(screen.getByRole('button', { name: '설치' }))

    await user.type(await screen.findByRole('textbox', { name: '무엇을 만드나요?' }), '할 일 앱')
    expect(sent(backend, 'POST', '/api/admin/install-hooks')).toEqual([{ bundles: ['record', 'safety'] }])
    expect(router.state.location.pathname).toBe('/setup')
    await user.click(screen.getByRole('button', { name: '첫 업무 만들기' }))

    expect(await screen.findByText('준비됐어요. 첫 업무 T01을 개미에게 맡겨 보세요.')).toBeInTheDocument()
    expect(sent(backend, 'PUT', '/api/projects/demo/direction-task')).toEqual([{ building: '할 일 앱', mustKeep: '', mustNotDo: '' }])
    await user.click(screen.getByRole('button', { name: '출근 명령 복사' }))
    expect(await navigator.clipboard.readText()).toBe('ilgaemi start T01')
    await user.click(screen.getByRole('link', { name: '홈으로' }))
    expect(router.state.location.pathname).toBe('/')
  })

  it('프로젝트 안을 고르면 git에서 빼기를 켠 채로 보내고, 검사 명령을 비우면 빈 목록을 보낸다', async () => {
    const user = userEvent.setup()
    const backend = serveSetup()
    renderSetupAt('/setup')

    await pickProject(user)
    await user.click(await screen.findByRole('radio', { name: /프로젝트 안/ }))
    expect(screen.getByRole('checkbox', { name: 'git에 올리지 않기' })).toBeChecked()
    await user.click(screen.getByRole('button', { name: '다음' }))
    await user.clear(await screen.findByRole('textbox', { name: '빠른 검사' }))
    await user.clear(screen.getByRole('textbox', { name: '전체 검사' }))
    await user.click(screen.getByRole('button', { name: '이대로 쓰기' }))

    await screen.findByRole('checkbox', { name: /^기록/ })
    expect(sent(backend, 'POST', '/api/projects')).toEqual([
      { name: 'demo', root: '/work/demo', vault: '/work/demo/ilgaemi', verify: { fast: [], full: [] }, excludeFromGit: true },
    ])
  })

  it('저장하기 전에 앞 단계를 다시 바꿀 수 있다', async () => {
    const user = userEvent.setup()
    const backend = serveSetup()
    renderSetupAt('/setup')

    await pickProject(user)
    await user.click(await screen.findByRole('button', { name: '다음' }))
    await user.click(await screen.findByRole('button', { name: '문서 위치 바꾸기' }))
    await user.click(screen.getByRole('radio', { name: '다른 폴더' }))
    expect(screen.getByRole('button', { name: '다음' })).toBeDisabled()
    await user.type(screen.getByRole('textbox', { name: '폴더 경로' }), '~/notes/demo')
    await user.click(screen.getByRole('button', { name: '다음' }))
    await user.click(await screen.findByRole('button', { name: '이대로 쓰기' }))

    await screen.findByRole('checkbox', { name: /^기록/ })
    expect(sent(backend, 'POST', '/api/projects')).toEqual([expect.objectContaining({ vault: '~/notes/demo' })])
    expect(sent(backend, 'PUT', '/api/projects/demo')).toHaveLength(0)
  })

  it('후보가 없으면 경로를 붙여넣게 하고, 없는 폴더는 알려준다', async () => {
    const user = userEvent.setup()
    serveSetup({ candidates: [] })
    renderSetupAt('/setup')

    expect(await screen.findByText('최근에 연 폴더를 찾지 못했어요. 경로를 붙여넣어 주세요.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '다음' })).toBeDisabled()
    await user.type(screen.getByRole('textbox', { name: '또는 경로 붙여넣기' }), '/nowhere')
    await user.click(screen.getByRole('button', { name: '다음' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('그 폴더를 찾지 못했어요.')
  })

  it('git 저장소가 아니면 서버의 안내와 명령을 팝업으로 보이고, 다시 확인해서 넘어간다', async () => {
    const user = userEvent.setup()
    const gitProblem = {
      type: '/problems/not-a-git-repository',
      message: 'git 저장소가 아니에요. 터미널에서 아래 명령을 실행한 뒤 다시 골라 주세요',
      command: "git init '/work/demo'",
      repository: null,
    }
    const backend = serveSetup({ folders: { '/work/demo': projectFolder('/work/demo', { gitProblem }) } })
    renderSetupAt('/setup')

    await pickProject(user)
    const dialog = await screen.findByRole('dialog', { name: 'git 저장소가 아니에요' })
    expect(within(dialog).getByText(gitProblem.message)).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: '복사' }))
    expect(await navigator.clipboard.readText()).toBe("git init '/work/demo'")

    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '다음' }))
    backend.folders['/work/demo'] = projectFolder('/work/demo')
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: '다시 확인' }))

    expect(await screen.findByRole('radio', { name: /프로젝트 밖/ })).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(backend.requests.filter((request) => request.method !== 'GET')).toHaveLength(0)
  })

  it('검사 명령을 못 찾으면 비워 두고, 셸 기호는 받지 않는다', async () => {
    const user = userEvent.setup()
    const backend = serveSetup({ folders: { '/work/demo': projectFolder('/work/demo', { checks: [] }) } })
    renderSetupAt('/setup')

    await pickProject(user)
    await user.click(await screen.findByRole('button', { name: '다음' }))
    expect(await screen.findByText(/찾은 명령이 없어요/)).toBeInTheDocument()
    await user.type(screen.getByRole('textbox', { name: '빠른 검사' }), 'make lint && make test')
    await user.click(screen.getByRole('button', { name: '이대로 쓰기' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('빠른 검사: 명령 하나만 적어 주세요.')
    expect(sent(backend, 'POST', '/api/projects')).toHaveLength(0)
  })

  it('설치에 실패하면 이유를 보이고 다시 설치하게 한다', async () => {
    const user = userEvent.setup()
    const backend = serveSetup({ installStatus: 409 })
    renderSetupAt('/setup')

    await registerWithDefaults(user)
    await user.click(await screen.findByRole('button', { name: '설치' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('설정 파일을 읽을 수 없어요')
    backend.installStatus = 200
    await user.click(screen.getByRole('button', { name: '다시 설치' }))
    expect(await screen.findByRole('textbox', { name: '무엇을 만드나요?' })).toBeInTheDocument()
  })

  it('문서 폴더에 이미 문서가 있어 방향 업무가 없으면 질문 없이 끝낸다', async () => {
    const user = userEvent.setup()
    serveSetup({ direction: null })
    renderSetupAt('/setup')

    await registerWithDefaults(user)
    await user.click(await screen.findByRole('button', { name: '설치' }))

    expect(await screen.findByText('준비됐어요.')).toBeInTheDocument()
    await waitFor(() => expect(screen.queryByRole('heading', { name: '방향 문서 초안' })).not.toBeInTheDocument())
    expect(screen.queryByRole('button', { name: '출근 명령 복사' })).not.toBeInTheDocument()
  })

  it('프로젝트만 등록돼 있으면 훅 고르기부터 이어 간다', async () => {
    serveSetup({ report: setupReport({ projects: [demoProject] }) })
    renderSetupAt('/setup')

    expect(await screen.findByRole('checkbox', { name: /^기록/ })).toBeInTheDocument()
    expect(step('훅 고르기')).toHaveAttribute('aria-current', 'step')
    expect(within(step('프로젝트 고르기')).getByText('/work/demo')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '프로젝트 고르기 바꾸기' })).toBeInTheDocument()
  })

  it('이미 끝난 상태로 들어오면 홈으로 보낸다', async () => {
    serveSetup({ report: setupReport({ projects: [demoProject], installed: true }) })
    const router = renderSetupAt('/setup')

    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })
})
