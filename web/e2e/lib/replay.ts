import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { hookFixturesDir, type Scenario, type ScenarioStep } from './scenario.ts'

export interface ReplayTarget {
  baseUrl: string
  token: string
  projectRoot: string
}

export interface HookResult {
  status: number
  body: string
}

function setPath(target: Record<string, unknown>, path: string, value: string): void {
  const keys = path.split('.')
  const last = keys.pop() as string
  let node = target
  for (const key of keys) {
    const next = node[key]
    if (typeof next !== 'object' || next === null) {
      node[key] = {}
    }
    node = node[key] as Record<string, unknown>
  }
  node[last] = value
}

export function buildHookBody(scenario: Scenario, step: ScenarioStep, stepIndex: number, projectRoot: string): { event: string; body: string; task: string } {
  const session = scenario.sessions[step.session]
  if (session === undefined) {
    throw new Error(`시나리오 ${scenario.name}에 세션 ${step.session}이 없어요`)
  }
  const payload = JSON.parse(readFileSync(join(hookFixturesDir, `${step.fixture}.json`), 'utf8')) as Record<string, unknown>
  payload.session_id = session.id
  const recordedCwd = String(payload.cwd)
  const sessionCwd = join(projectRoot, session.dir)
  payload.cwd = sessionCwd
  const toolInput = payload.tool_input as { file_path?: unknown } | undefined
  if (typeof toolInput?.file_path === 'string' && toolInput.file_path.startsWith(`${recordedCwd}/`)) {
    toolInput.file_path = `${sessionCwd}${toolInput.file_path.slice(recordedCwd.length)}`
  }
  if (typeof payload.tool_use_id === 'string') {
    payload.tool_use_id = `${payload.tool_use_id}-${session.id.slice(0, 4)}-${stepIndex}`
  }
  for (const [path, value] of Object.entries(step.set ?? {})) {
    setPath(payload, path, value)
  }
  return { event: String(payload.hook_event_name), body: JSON.stringify(payload), task: session.task }
}

export async function sendHook(
  target: ReplayTarget,
  event: string,
  body: string,
  options: { token?: string; task?: string } = {},
): Promise<HookResult> {
  const headers: Record<string, string> = { 'Content-Type': 'application/json', Authorization: `Bearer ${options.token ?? target.token}` }
  if (options.task !== undefined) {
    headers['X-Ilgaemi-Task'] = options.task
  }
  const response = await fetch(`${target.baseUrl}/hooks/${event}`, { method: 'POST', headers, body })
  return { status: response.status, body: await response.text() }
}

export async function replayStep(scenario: Scenario, stepIndex: number, target: ReplayTarget, options: { token?: string } = {}): Promise<HookResult> {
  const step = scenario.steps[stepIndex]
  if (step === undefined) {
    throw new Error(`시나리오 ${scenario.name}에 ${stepIndex}번째 단계가 없어요`)
  }
  const { event, body, task } = buildHookBody(scenario, step, stepIndex, target.projectRoot)
  return sendHook(target, event, body, { ...options, task })
}

export async function replayAll(
  scenario: Scenario,
  target: ReplayTarget,
  onStep: (step: ScenarioStep, index: number) => void = () => {},
  sleep: (ms: number) => Promise<void> = (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
): Promise<void> {
  for (const [index, step] of scenario.steps.entries()) {
    onStep(step, index)
    const result = await replayStep(scenario, index, target)
    if (result.status !== 200) {
      throw new Error(`훅 ${step.fixture}이(가) ${result.status}로 거절됐어요`)
    }
    await sleep(step.pauseMs)
  }
}
