import type { SessionSummary } from '../features/sessions/types'

const loadedAt = new Date()

export function localTime(day: number, hour: number, minute: number): string {
  return new Date(2026, 11, day, hour, minute).toISOString()
}

export function sessionAt(now: Date, overrides: Partial<SessionSummary> = {}): SessionSummary {
  const before = (millis: number): string => new Date(now.getTime() - millis).toISOString()
  return {
    id: 'a90f3c11-0000',
    projectId: 'ilgaemi',
    state: 'active',
    taskId: 'T31',
    taskTitle: 'ProcessRunner',
    role: '백엔드',
    branch: 'ilgaemi/T31',
    startedAt: before(64 * 60_000),
    lastEventAt: before(12_000),
    endedAt: null,
    elapsedMillis: 64 * 60_000,
    lastTool: { tool: 'Edit', target: 'server/ProcessRunner.kt', at: before(12_000) },
    filesEditedWithoutTask: 0,
    ...overrides,
  }
}

export function session(overrides: Partial<SessionSummary> = {}): SessionSummary {
  return sessionAt(loadedAt, overrides)
}
