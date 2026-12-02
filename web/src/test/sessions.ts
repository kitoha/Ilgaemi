import type { SessionSummary } from '../features/sessions/types'

const loadedAt = Date.now()

export function localTime(day: number, hour: number, minute: number): string {
  return new Date(2026, 11, day, hour, minute).toISOString()
}

export function session(overrides: Partial<SessionSummary> = {}): SessionSummary {
  return {
    id: 'a90f3c11-0000',
    projectId: 'ilgaemi',
    state: 'active',
    taskId: 'T31',
    taskTitle: 'ProcessRunner',
    role: '백엔드',
    branch: 'ilgaemi/T31',
    startedAt: new Date(loadedAt - 64 * 60_000).toISOString(),
    lastEventAt: new Date(loadedAt - 12_000).toISOString(),
    endedAt: null,
    elapsedMillis: 64 * 60_000,
    lastTool: { tool: 'Edit', target: 'server/ProcessRunner.kt', at: new Date(loadedAt - 12_000).toISOString() },
    filesEditedWithoutTask: 0,
    ...overrides,
  }
}
