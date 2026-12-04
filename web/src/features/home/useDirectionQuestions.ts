import { useQueries } from '@tanstack/react-query'
import { queryOptions } from '../../api/queries'

export interface DirectionQuestion {
  projectId: string
  taskId: string
}

export function useDirectionQuestions(projectIds: readonly string[]): DirectionQuestion[] {
  const results = useQueries({
    queries: projectIds.map((projectId) => ({ ...queryOptions.directionTask(projectId), retry: false })),
  })
  return projectIds.flatMap((projectId, index) => {
    const task = results[index]?.data
    return task?.state === '할 일' && !task.answered ? [{ projectId, taskId: task.taskId }] : []
  })
}
