import { type ChildProcess, execFileSync, spawn } from 'node:child_process'
import { createWriteStream, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { findJava } from './java.ts'
import { documentsDir, type Scenario, type ScenarioTask } from './scenario.ts'

const here = dirname(fileURLToPath(import.meta.url))
const repoRoot = resolve(here, '..', '..', '..')

export interface RunningDaemon {
  baseUrl: string
  token: string
  directorToken: string
  projectRoot: string
  home: string
  logFile: string
  openUrl(next?: string): Promise<string>
  directorCookie(): Promise<string>
  stop(): Promise<void>
}

export async function requestOpenUrl(baseUrl: string, directorToken: string, next?: string): Promise<string> {
  const query = next === undefined ? '' : `?next=${encodeURIComponent(next)}`
  const response = await fetch(`${baseUrl}/api/auth/open-url${query}`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${directorToken}` },
  })
  if (!response.ok) {
    throw new Error(`일회용 URL을 받지 못했어요 (${response.status}): ${await response.text()}`)
  }
  return ((await response.json()) as { url: string }).url
}

export async function loginAsDirector(baseUrl: string, directorToken: string): Promise<string> {
  const opened = await fetch(await requestOpenUrl(baseUrl, directorToken), { redirect: 'manual' })
  const cookie = opened.headers.get('set-cookie')
  if (cookie === null) {
    throw new Error(`화면 쿠키를 받지 못했어요 (${opened.status})`)
  }
  return cookie.split(';')[0] as string
}

export function findJar(): string {
  const explicit = process.env.ILGAEMI_JAR
  if (explicit) {
    return explicit
  }
  const libs = join(repoRoot, 'server', 'build', 'libs')
  const jar = existsSync(libs) ? readdirSync(libs).find((name) => name.endsWith('.jar') && !name.endsWith('-plain.jar')) : undefined
  if (jar === undefined) {
    throw new Error('실행할 jar가 없어요. 저장소 루트에서 ./gradlew build를 먼저 돌려 주세요 (ILGAEMI_JAR로 경로를 줄 수도 있어요).')
  }
  return join(libs, jar)
}

function utf8Locale(): string {
  return process.platform === 'darwin' ? 'en_US.UTF-8' : 'C.UTF-8'
}

function freePort(): Promise<number> {
  return new Promise((resolvePort, reject) => {
    const probe = createServer()
    probe.once('error', reject)
    probe.listen(0, '127.0.0.1', () => {
      const address = probe.address()
      const port = typeof address === 'object' && address !== null ? address.port : 0
      probe.close(() => {
        resolvePort(port)
      })
    })
  })
}

function git(directory: string, args: string[]): void {
  execFileSync('git', args, { cwd: directory, stdio: 'ignore' })
}

function documentBody(task: ScenarioTask): string {
  return task.document === undefined ? `# ${task.title}\n` : readFileSync(join(documentsDir, task.document), 'utf8')
}

export function prepareProject(scenario: Scenario, projectRoot: string): void {
  const vault = join(projectRoot, 'vault', '업무')
  mkdirSync(vault, { recursive: true })
  for (const task of scenario.tasks) {
    writeFileSync(
      join(vault, `${task.id}-${task.title.replace(/\s+/g, '-')}.md`),
      ['---', `id: ${task.id}`, 'schema: 1', `state: ${task.state}`, `role: ${task.role}`, `deps: [${(task.deps ?? []).join(', ')}]`, '---', '', documentBody(task)].join('\n'),
    )
  }
  for (const session of Object.values(scenario.sessions)) {
    const directory = join(projectRoot, session.dir)
    mkdirSync(directory, { recursive: true })
    git(directory, ['init', '--quiet', '-b', session.branch])
  }
}

async function isHealthy(baseUrl: string): Promise<boolean> {
  try {
    return (await fetch(`${baseUrl}/actuator/health`)).ok
  } catch {
    return false
  }
}

async function waitUntilHealthy(baseUrl: string, child: ChildProcess, logFile: string): Promise<void> {
  const deadline = Date.now() + 90_000
  while (Date.now() < deadline) {
    if (child.exitCode !== null) {
      throw new Error(`서버가 일찍 끝났어요 (종료 코드 ${child.exitCode}). 로그: ${logFile}\n${readFileSync(logFile, 'utf8').slice(-2000)}`)
    }
    if (await isHealthy(baseUrl)) {
      return
    }
    await new Promise((r) => setTimeout(r, 300))
  }
  throw new Error(`서버가 90초 안에 뜨지 않았어요. 로그: ${logFile}`)
}

export function projectEntry(scenario: Scenario, projectRoot: string): string[] {
  return ['  projects:', `    - name: ${scenario.project.name}`, `      root: ${projectRoot}`, `      vault: ${join(projectRoot, 'vault')}`]
}

export function configText(port: number, projectLines: string[]): string {
  return ['ilgaemi:', '  schema: 1', `  port: ${port}`, '  notifications:', '    enabled: false', ...projectLines, ''].join('\n')
}

const WARM_UP_TIMEOUT_MS = 60_000

async function warmUp(baseUrl: string, directorToken: string, projectName: string | null): Promise<void> {
  const cookie = await loginAsDirector(baseUrl, directorToken)
  const paths = ['/api/projects', '/api/sessions', '/api/inbox', '/api/role-characters', '/api/setup']
  if (projectName !== null) {
    paths.push(`/api/projects/${encodeURIComponent(projectName)}/tasks`)
  }
  await Promise.allSettled(
    paths.map((path) => fetch(`${baseUrl}${path}`, { headers: { Cookie: cookie }, signal: AbortSignal.timeout(WARM_UP_TIMEOUT_MS) }).then((response) => response.arrayBuffer())),
  )
}

export async function startDaemon(scenario: Scenario, options: { logDirectory?: string; registerProject?: boolean } = {}): Promise<RunningDaemon> {
  const registerProject = options.registerProject ?? true
  const java = findJava()
  const jar = findJar()
  const base = realpathSync(mkdtempSync(join(tmpdir(), 'ilgaemi-e2e-')))
  const home = join(base, 'home')
  const projectRoot = join(base, 'project')
  mkdirSync(join(home, '.ilgaemi'), { recursive: true })
  mkdirSync(projectRoot, { recursive: true })
  prepareProject(scenario, projectRoot)

  const port = await freePort()
  writeFileSync(
    join(home, '.ilgaemi', 'config.yml'),
    configText(port, registerProject ? projectEntry(scenario, projectRoot) : []),
  )

  const logDirectory = options.logDirectory ?? base
  mkdirSync(logDirectory, { recursive: true })
  const logFile = join(logDirectory, 'server.log')
  const log = createWriteStream(logFile)
  const child = spawn(java, ['--enable-native-access=ALL-UNNAMED', `-Duser.home=${home}`, '-jar', jar], {
    cwd: base,
    stdio: ['ignore', 'pipe', 'pipe'],
    env: { PATH: process.env.PATH ?? '', LC_ALL: utf8Locale() },
  })
  child.stdout.pipe(log)
  child.stderr.pipe(log)

  const baseUrl = `http://127.0.0.1:${port}`
  try {
    await waitUntilHealthy(baseUrl, child, logFile)
  } catch (failure) {
    child.kill('SIGKILL')
    throw failure
  }

  const directorToken = readFileSync(join(home, '.ilgaemi', 'director-token'), 'utf8').trim()
  await warmUp(baseUrl, directorToken, registerProject ? scenario.project.name : null)
  return {
    baseUrl,
    token: readFileSync(join(home, '.ilgaemi', 'hook-token'), 'utf8').trim(),
    directorToken,
    projectRoot,
    home,
    logFile,
    openUrl: (next) => requestOpenUrl(baseUrl, directorToken, next),
    directorCookie: () => loginAsDirector(baseUrl, directorToken),
    async stop() {
      if (child.exitCode === null) {
        child.kill('SIGTERM')
        await new Promise<void>((done) => {
          const timer = setTimeout(() => {
            child.kill('SIGKILL')
          }, 15_000)
          child.once('exit', () => {
            clearTimeout(timer)
            done()
          })
        })
      }
      log.end()
      rmSync(base, { recursive: true, force: true, maxRetries: 3 })
    },
  }
}
