import { useMutation, useQueryClient } from '@tanstack/react-query'
import { apiFetch } from '../../api/client'
import { queryKeys } from '../../api/queries'
import type { TaskDetail } from './columns'

export const rejectCategories = [
  { code: 'test-missing', label: '테스트 부족' },
  { code: 'criteria-unmet', label: '완료 기준 미충족' },
  { code: 'design-mismatch', label: '설계와 다름' },
] as const

export interface DecisionTarget {
  projectId: string
  taskId: string
}

function useTaskAction<Input>(request: (target: DecisionTarget, input: Input) => Promise<TaskDetail>) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ target, input }: { target: DecisionTarget; input: Input }) => request(target, input),
    onSuccess: async (detail, { target }) => {
      queryClient.setQueryData(queryKeys.task(target.taskId, target.projectId), detail)
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.board(target.projectId) }),
        queryClient.invalidateQueries({ queryKey: queryKeys.inbox() }),
        queryClient.invalidateQueries({ queryKey: queryKeys.projects() }),
      ])
    },
    onError: async (_error, { target }) => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.board(target.projectId) })
      await queryClient.invalidateQueries({ queryKey: queryKeys.task(target.taskId) })
    },
  })
}

function path(target: DecisionTarget, action: 'approve' | 'reject' | 'redirect' | 'answer'): string {
  return `/api/tasks/${encodeURIComponent(target.taskId)}/${action}?project=${encodeURIComponent(target.projectId)}`
}

export function useApprove() {
  return useTaskAction<void>((target) => apiFetch<TaskDetail>(path(target, 'approve'), { method: 'POST' }))
}

export type SendBack = 'reject' | 'redirect'

export function useSendBack(action: SendBack) {
  return useTaskAction<{ category: string | null; reason: string }>((target, input) =>
    apiFetch<TaskDetail>(path(target, action), { method: 'POST', json: { category: input.category, reason: input.reason } }),
  )
}

export function useAnswer() {
  return useTaskAction<string>((target, text) => apiFetch<TaskDetail>(path(target, 'answer'), { method: 'POST', json: { text } }))
}
