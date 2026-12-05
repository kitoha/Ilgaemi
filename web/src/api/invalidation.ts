import type { QueryClient } from '@tanstack/react-query'
import type { StreamEvent } from './events'
import { queryKeys, type QueryKey } from './queries'

export const invalidationWindowMs = 250

export function keysToInvalidate(event: StreamEvent): QueryKey[] {
  switch (event.name) {
    case 'task.updated':
      return [
        queryKeys.task(event.data.taskId),
        queryKeys.board(event.data.projectId),
        queryKeys.historyOf(event.data.projectId),
        queryKeys.inbox(),
        queryKeys.directionTask(event.data.projectId),
      ]
    case 'activity.updated':
      return [queryKeys.activities(event.data.projectId)]
    case 'session.updated':
      return [queryKeys.sessions(), queryKeys.roleCharacters(), queryKeys.inbox()]
    case 'verification.started':
      return [queryKeys.task(event.data.taskId)]
    case 'verification.finished':
      return [
        queryKeys.task(event.data.taskId),
        queryKeys.taskFiles(event.data.taskId),
        queryKeys.inbox(),
      ]
    case 'setup.updated':
      return [queryKeys.setup()]
    default:
      return []
  }
}

export interface InvalidationBatcher {
  enqueue(keys: readonly QueryKey[]): void
  dispose(): void
}

export function createInvalidationBatcher(
  queryClient: Pick<QueryClient, 'invalidateQueries'>,
  windowMs: number = invalidationWindowMs,
): InvalidationBatcher {
  const pending = new Map<string, QueryKey>()
  let timer: ReturnType<typeof setTimeout> | null = null

  function flush() {
    timer = null
    const keys = [...pending.values()]
    pending.clear()
    for (const queryKey of keys) {
      void queryClient.invalidateQueries({ queryKey })
    }
  }

  return {
    enqueue(keys) {
      for (const key of keys) {
        pending.set(JSON.stringify(key), key)
      }
      if (pending.size > 0 && timer === null) {
        timer = setTimeout(flush, windowMs)
      }
    },
    dispose() {
      if (timer !== null) {
        clearTimeout(timer)
        timer = null
      }
      pending.clear()
    },
  }
}
