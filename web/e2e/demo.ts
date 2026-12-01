import { spawn } from 'node:child_process'
import { startDaemon, type RunningDaemon } from './lib/daemon.ts'
import { replayAll, type ReplayTarget } from './lib/replay.ts'
import { loadScenario } from './lib/scenario.ts'

const scenarioName = process.argv[2] ?? 'two-sessions'
const scenario = loadScenario(scenarioName)

function openBrowser(url: string): void {
  if (process.env.ILGAEMI_NO_BROWSER === '1') {
    return
  }
  const opener = process.platform === 'darwin' ? 'open' : 'xdg-open'
  const child = spawn(opener, [url], { stdio: 'ignore', detached: true })
  child.on('error', () => {
    console.log(`브라우저를 열지 못했어요. 직접 열어 주세요: ${url}`)
  })
  child.unref()
}

let daemon: RunningDaemon | undefined
let stopping = false

async function shutdown(code: number): Promise<void> {
  if (stopping) {
    return
  }
  stopping = true
  console.log('\n끄는 중이에요. 서버와 임시 폴더를 정리해요.')
  if (daemon !== undefined) {
    await daemon.stop()
  }
  process.exit(code)
}

process.on('SIGINT', () => void shutdown(0))
process.on('SIGTERM', () => void shutdown(0))

try {
  console.log('서버를 띄우는 중이에요...')
  daemon = await startDaemon(scenario)
} catch (failure) {
  console.error((failure as Error).message)
  process.exit(1)
}

const openUrl = await daemon.openUrl('/sessions')
console.log(`일개미가 떴어요: ${daemon.baseUrl}/sessions`)
console.log('(임시 홈에서 돌아요. 실제 ~/.ilgaemi와 ~/.claude는 건드리지 않아요.)')
console.log(`화면은 일회용 주소로 열어요. 브라우저가 안 열리면 2분 안에 이 주소를 직접 열어 주세요: ${openUrl}`)
openBrowser(openUrl)

await new Promise((resolve) => setTimeout(resolve, 3000))
const target: ReplayTarget = { baseUrl: daemon.baseUrl, token: daemon.token, projectRoot: daemon.projectRoot }
await replayAll(scenario, target, (step, index) => {
  console.log(`[${index + 1}/${scenario.steps.length}] ${step.label}`)
})
console.log('흐름이 끝났어요. 화면은 그대로 두었어요. Ctrl+C를 누르면 정리하고 끝내요.')
await new Promise(() => {})
