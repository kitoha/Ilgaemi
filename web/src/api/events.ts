export const streamEventNames = [
  'hello',
  'ping',
  'task.updated',
  'activity.updated',
  'session.updated',
  'verification.started',
  'verification.finished',
  'setup.updated',
] as const

export type StreamEventName = (typeof streamEventNames)[number]

export type StreamEvent =
  | { name: 'hello'; data: { buildId: string } }
  | { name: 'ping'; data: null }
  | { name: 'task.updated'; data: { taskId: string; projectId: string } }
  | { name: 'session.updated'; data: { sessionId: string } }
  | { name: 'activity.updated'; data: { projectId: string } }
  | { name: 'verification.started'; data: { taskId: string } }
  | { name: 'verification.finished'; data: { taskId: string } }
  | { name: 'setup.updated'; data: null }

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function isNonEmptyString(value: unknown): value is string {
  return typeof value === 'string' && value.length > 0
}

export function isStreamEventName(name: string): name is StreamEventName {
  return (streamEventNames as readonly string[]).includes(name)
}

export function parseStreamEvent(name: string, rawData: string): StreamEvent | null {
  if (!isStreamEventName(name)) {
    return null
  }
  if (name === 'ping' || name === 'setup.updated') {
    return { name, data: null }
  }
  let data: unknown
  try {
    data = JSON.parse(rawData)
  } catch {
    return null
  }
  if (!isRecord(data)) {
    return null
  }
  switch (name) {
    case 'hello':
      return isNonEmptyString(data.buildId) ? { name, data: { buildId: data.buildId } } : null
    case 'task.updated':
      return isNonEmptyString(data.taskId) && isNonEmptyString(data.projectId)
        ? { name, data: { taskId: data.taskId, projectId: data.projectId } }
        : null
    case 'activity.updated':
      return isNonEmptyString(data.projectId) ? { name, data: { projectId: data.projectId } } : null
    case 'session.updated':
      return isNonEmptyString(data.sessionId) ? { name, data: { sessionId: data.sessionId } } : null
    case 'verification.started':
    case 'verification.finished':
      return isNonEmptyString(data.taskId) ? { name, data: { taskId: data.taskId } } : null
  }
}
