import { describeError } from '../../api/errors'
import { isApiError, problemTypes } from '../../api/client'
import type { SetupReport } from '../../api/queries'
import { formatCommand } from './commands'

export type StepId = 'project' | 'vault' | 'checks' | 'hooks' | 'direction'
export type StepStatus = 'done' | 'current' | 'waiting'

export const stepTitles: Record<StepId, string> = {
  project: '프로젝트 고르기',
  vault: '문서 위치',
  checks: '검사 명령',
  hooks: '훅 고르기',
  direction: '방향 문서 초안',
}

export const stepNumbers: Record<StepId, number> = { project: 1, vault: 2, checks: 3, hooks: 4, direction: 5 }

export const bundleTexts: Record<string, { label: string; effect: string }> = {
  record: { label: '기록', effect: '세션이 보이고 한 일이 남아요' },
  safety: { label: '안전장치', effect: '끄면: 막지 못하고 기록만 남아요' },
  gate: { label: '퇴근 관문', effect: '끄면: 근거 없는 완료가 판정 대기로 올 수 있어요' },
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

export function startCommand(taskId: string, projectName: string, projectCount: number): string {
  const command = `ilgaemi start ${taskId}`
  return projectCount > 1 ? `${command} --project ${formatCommand([projectName])}` : command
}

export function setupErrorMessage(error: unknown): string {
  if (isApiError(error) && error.status !== 401 && error.type !== problemTypes.unreachable && error.detail !== '') {
    return error.detail
  }
  if (error instanceof Error && !isApiError(error)) {
    return error.message
  }
  return describeError(error)
}
