import type { DirectionTask, ProjectCandidate, ProjectFolder, ProjectRequest, SetupProject, SetupReport } from '../api/queries'
import { demoProject, hookBundles, setupReport } from './setupReport'

export interface SetupBackend {
  report: SetupReport
  candidates: ProjectCandidate[]
  folders: Record<string, ProjectFolder>
  direction: DirectionTask | null
  installStatus: number
  requests: { method: string; path: string; body: unknown }[]
}

export function projectFolder(path: string, overrides: Partial<ProjectFolder> = {}): ProjectFolder {
  return {
    path,
    suggestedName: path.split('/').pop() ?? path,
    registeredAs: null,
    gitProblem: null,
    checks: [{ tool: 'pnpm', fast: ['pnpm', 'test'], full: ['pnpm', 'build'] }],
    ...overrides,
  }
}

export function candidate(path: string): ProjectCandidate {
  return { path, suggestedName: path.split('/').pop() ?? path, registeredAs: null, gitProblem: null, lastOpenedAt: 0 }
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status })
}

function problem(status: number, type: string, detail: string): Response {
  return json({ status, type, detail }, status)
}

function projectOf(request: ProjectRequest, previous: SetupProject): SetupProject {
  return {
    name: request.name ?? previous.name,
    root: request.root ?? previous.root,
    vault: request.vault ?? previous.vault,
    problems: [],
    verify: request.verify ?? previous.verify,
  }
}

export function serveSetup(overrides: Partial<SetupBackend> = {}): SetupBackend {
  const backend: SetupBackend = {
    report: setupReport(),
    candidates: [candidate('/work/demo')],
    folders: { '/work/demo': projectFolder('/work/demo') },
    direction: { taskId: 'T01', state: '할 일', answered: false },
    installStatus: 200,
    requests: [],
    ...overrides,
  }

  function handle(method: string, url: URL, body: unknown): Response {
    const path = url.pathname
    if (path === '/api/setup') {
      return json(backend.report)
    }
    if (path === '/api/project-candidates') {
      return json(backend.candidates)
    }
    if (path === '/api/project-folders') {
      const requested = url.searchParams.get('path') ?? ''
      const folder = backend.folders[requested]
      return folder ? json(folder) : problem(400, '/problems/invalid-request', `폴더가 없어요: ${requested}`)
    }
    if (path === '/api/projects' && method === 'POST') {
      const project = projectOf(body as ProjectRequest, demoProject)
      backend.report = { ...backend.report, projects: [...backend.report.projects, project] }
      return json({ ...project, vaultCreated: true, excludedFromGit: false }, 201)
    }
    if (/^\/api\/projects\/[^/]+\/direction-task$/.test(path)) {
      if (backend.direction === null) {
        return problem(404, '/problems/no-direction-task', '방향 문서 초안 업무가 없어요')
      }
      if (method === 'PUT') {
        backend.direction = { ...backend.direction, answered: true }
      }
      return json(backend.direction)
    }
    if (/^\/api\/projects\/[^/]+$/.test(path) && method === 'PUT') {
      const name = decodeURIComponent(path.split('/').pop() ?? '')
      const projects = backend.report.projects.map((project) => (project.name === name ? projectOf(body as ProjectRequest, project) : project))
      backend.report = { ...backend.report, projects }
      return json(projects.find((project) => project.name === name))
    }
    if (path === '/api/admin/install-hooks/preview') {
      return json({ settingsPath: '/s.json', bundles: (body as { bundles: string[] }).bundles, added: [], updated: [], removed: [], addition: '{"hooks":{}}' })
    }
    if (path === '/api/admin/install-hooks') {
      if (backend.installStatus !== 200) {
        return problem(backend.installStatus, '/problems/settings-unreadable', '설정 파일을 읽을 수 없어요')
      }
      const { bundles } = body as { bundles: string[] }
      backend.report = { ...backend.report, hooks: { ...backend.report.hooks, installed: true, bundles: hookBundles(bundles, true) } }
      return json({ settingsPath: '/s.json', bundles, added: [], updated: [], removed: [] })
    }
    return json([])
  }

  vi.stubGlobal(
    'fetch',
    vi.fn((input: string, init?: RequestInit) => {
      const url = new URL(input, 'http://127.0.0.1')
      const method = init?.method ?? 'GET'
      const body: unknown = typeof init?.body === 'string' ? JSON.parse(init.body) : undefined
      backend.requests.push({ method, path: url.pathname, body })
      return Promise.resolve(handle(method, url, body))
    }),
  )
  return backend
}

export function sent(backend: SetupBackend, method: string, path: string): unknown[] {
  return backend.requests.filter((request) => request.method === method && request.path === path).map((request) => request.body)
}
