import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readdirSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { startDaemon } from './lib/daemon.ts'
import { findJava } from './lib/java.ts'
import { loadScenario } from './lib/scenario.ts'

const webRoot = resolve(import.meta.dirname, '..')
const dumpDirectory = join(webRoot, 'e2e-results', 'startup-stall')
const runs = Number(process.argv[2] ?? '50')
const carriers = Number(process.env.STARTUP_STALL_CPUS ?? '2')
const STALL_LIMIT_MS = 10_000

function assetPaths(): string[] {
  const assets = join(webRoot, 'dist', 'assets')
  return existsSync(assets) ? readdirSync(assets).map((name) => `/assets/${name}`) : []
}

function jcmd(): string {
  const java = findJava()
  return java.includes('/') ? join(dirname(java), 'jcmd') : 'jcmd'
}

function dumpThreads(pid: number, run: number): string {
  mkdirSync(dumpDirectory, { recursive: true })
  const file = join(dumpDirectory, `run-${run}.json`)
  execFileSync(jcmd(), [String(pid), 'Thread.dump_to_file', '-overwrite', '-format=json', file], { stdio: 'ignore' })
  return file
}

async function firstScreenLoad(run: number): Promise<string | null> {
  const scenario = loadScenario('home')
  const daemon = await startDaemon(scenario, { jvmArgs: [`-XX:ActiveProcessorCount=${carriers}`] })
  try {
    const cookie = await daemon.directorCookie()
    const paths = ['/', ...assetPaths(), '/api/projects', '/api/sessions', '/api/inbox', '/api/role-characters', '/api/setup', `/api/projects/${scenario.project.name}/tasks`]
    const loads = Promise.allSettled(
      paths.map((path) => fetch(`${daemon.baseUrl}${path}`, { headers: { Cookie: cookie }, signal: AbortSignal.timeout(STALL_LIMIT_MS * 2) }).then((response) => response.arrayBuffer())),
    )
    const finished = await Promise.race([loads.then(() => true), new Promise<false>((done) => setTimeout(() => done(false), STALL_LIMIT_MS))])
    return finished ? null : dumpThreads(daemon.pid, run)
  } finally {
    await daemon.stop()
  }
}

let stalls = 0
for (let run = 1; run <= runs; run++) {
  const dump = await firstScreenLoad(run)
  if (dump !== null) {
    stalls++
    console.log(`${run}/${runs}: 첫 화면 요청이 ${STALL_LIMIT_MS / 1000}초 안에 끝나지 않았어요. 스레드 덤프: ${dump}`)
  } else {
    console.log(`${run}/${runs}: 정상`)
  }
}
console.log(`운반 스레드 ${carriers}개로 ${runs}번 띄워서 ${stalls}번 멈췄어요`)
process.exit(stalls === 0 ? 0 : 1)
