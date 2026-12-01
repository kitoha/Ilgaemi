import type { SetupReport } from '../../api/queries'

export type StepId = 'daemon' | 'project' | 'hooks'
export type StepStatus = 'done' | 'current' | 'waiting'

export interface SetupStep {
  id: StepId
  number: number
  title: string
  status: StepStatus
}

export function readSetup(value: unknown): SetupReport | null {
  if (typeof value !== 'object' || value === null) {
    return null
  }
  const candidate = value as Partial<SetupReport>
  const valid =
    typeof candidate.daemon?.url === 'string' &&
    typeof candidate.config?.path === 'string' &&
    Array.isArray(candidate.projects) &&
    typeof candidate.hooks?.installed === 'boolean'
  return valid ? (value as SetupReport) : null
}

export function isSetupComplete(report: SetupReport): boolean {
  return report.projects.length > 0 && report.hooks.installed
}

export function buildSteps(report: SetupReport): SetupStep[] {
  const projectDone = report.projects.length > 0
  const hooksDone = report.hooks.installed
  const currentId: StepId | null = !projectDone ? 'project' : !hooksDone ? 'hooks' : null
  const statusOf = (id: StepId, done: boolean): StepStatus => (done ? 'done' : id === currentId ? 'current' : 'waiting')
  return [
    { id: 'daemon', number: 1, title: '데몬 실행', status: 'done' },
    { id: 'project', number: 2, title: '프로젝트 등록', status: statusOf('project', projectDone) },
    { id: 'hooks', number: 3, title: '훅 설치', status: statusOf('hooks', hooksDone) },
  ]
}

export const installHooksCommand = 'ilgaemi install-hooks'

export const configExample = ['ilgaemi:', '  projects:', '    - name: ilgaemi', '      root: ~/Desktop/Projects/ilgaemi', '      vault: ~/Desktop/Projects/ilgaemi/vault'].join('\n')

export function daemonAddress(report: SetupReport): string {
  return report.daemon.url.replace(/^https?:\/\//, '')
}
