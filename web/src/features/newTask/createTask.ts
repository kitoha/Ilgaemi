import { useMutation, useQueryClient } from '@tanstack/react-query'
import { apiPost, isApiError } from '../../api/client'
import { describeError } from '../../api/errors'
import { queryKeys } from '../../api/queries'
import type { components } from '../../api/schema'
import type { TaskDetail } from '../board/columns'

export type NewTask = components['schemas']['NewTaskRequest']

const STATUSES_WITH_SERVER_REASON = [400, 404, 409]

export function creationFailure(error: unknown): string {
  if (isApiError(error) && STATUSES_WITH_SERVER_REASON.includes(error.status) && error.detail !== '') {
    return error.detail
  }
  return describeError(error)
}

export function useCreateTask() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ projectId, task }: { projectId: string; task: NewTask }) =>
      apiPost<TaskDetail>(`/api/projects/${encodeURIComponent(projectId)}/tasks`, task),
    onSuccess: (_, { projectId }) =>
      Promise.all(
        [queryKeys.board(projectId), queryKeys.inbox(), queryKeys.projects()].map((queryKey) => client.invalidateQueries({ queryKey })),
      ),
  })
}
