import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

export interface ScenarioTask {
  id: string
  title: string
  role: string
  state: string
  deps?: string[]
  document?: string
}

export interface ScenarioSession {
  id: string
  dir: string
  branch: string
  task: string
}

export interface ScenarioStep {
  label: string
  session: string
  fixture: string
  set?: Record<string, string>
  pauseMs: number
}

export interface Scenario {
  name: string
  project: { name: string }
  tasks: ScenarioTask[]
  sessions: Record<string, ScenarioSession>
  steps: ScenarioStep[]
}

const here = dirname(fileURLToPath(import.meta.url))

export const scenariosDir = join(here, '..', 'scenarios')

export const documentsDir = join(scenariosDir, 'documents')

export const filesDir = join(scenariosDir, 'files')

export const hookFixturesDir = join(here, '..', '..', '..', 'server', 'src', 'test', 'resources', 'hooks')

export function loadScenario(name: string): Scenario {
  return JSON.parse(readFileSync(join(scenariosDir, `${name}.json`), 'utf8')) as Scenario
}
