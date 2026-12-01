import { useMutation, useQueryClient } from '@tanstack/react-query'
import { apiFetch } from '../../api/client'
import { queryKeys } from '../../api/queries'
import type { TaskDetail } from './columns'

export const rejectCategories = [
  { code: 'test-missing', label: '테스트 부족' },
  { code: 'criteria-unmet', label: '완료 기준 미충족' },
  { code: 'design-mismatch', label: '설계와 다름' },
] as const

interface DecisionTarget {
  projectId: string
  taskId: string
}

function useDecision(request: (target: DecisionTarget, input: { category: string | null; reason: string }) => Promise<TaskDetail>) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ target, category, reason }: { target: DecisionTarget; category: string | null; reason: string }) =>
      request(target, { category, reason }),
    onSuccess: async (detail, { target }) => {
      queryClient.setQueryData(queryKeys.task(target.taskId), detail)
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

function path(target: DecisionTarget, action: 'approve' | 'reject'): string {
  return `/api/tasks/${encodeURIComponent(target.taskId)}/${action}?project=${encodeURIComponent(target.projectId)}`
}

export function useApprove() {
  return useDecision((target) => apiFetch<TaskDetail>(path(target, 'approve'), { method: 'POST' }))
}

export function useReject() {
  return useDecision((target, input) =>
    apiFetch<TaskDetail>(path(target, 'reject'), { method: 'POST', json: { category: input.category, reason: input.reason } }),
  )
}
