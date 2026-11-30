import type { SessionList, SessionSummary } from './types'

export interface SessionGroups {
  working: SessionSummary[]
  attention: SessionSummary[]
  endedToday: SessionSummary[]
}

export function readSessions(data: unknown): SessionSummary[] {
  const sessions = (data as Partial<SessionList> | null | undefined)?.sessions
  return Array.isArray(sessions) ? sessions : []
}

function isSameLocalDay(left: Date, right: Date): boolean {
  return (
    left.getFullYear() === right.getFullYear() &&
    left.getMonth() === right.getMonth() &&
    left.getDate() === right.getDate()
  )
}

export function needsAttention(session: SessionSummary): boolean {
  return session.filesEditedWithoutTask > 0
}

export function groupSessions(sessions: readonly SessionSummary[], now: Date): SessionGroups {
  const groups: SessionGroups = { working: [], attention: [], endedToday: [] }
  for (const session of sessions) {
    if (needsAttention(session)) {
      groups.attention.push(session)
    } else if (session.state === 'active') {
      groups.working.push(session)
    } else if (session.endedAt !== null && isSameLocalDay(new Date(session.endedAt), now)) {
      groups.endedToday.push(session)
    }
  }
  return groups
}
