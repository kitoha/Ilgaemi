import { useMutation, useQueryClient } from '@tanstack/react-query'
import { apiPost } from '../../api/client'
import { queryKeys } from '../../api/queries'
import type { components } from '../../api/schema'

export type DailySummary = components['schemas']['DailySummary']
export type DirectionCheck = components['schemas']['DirectionCheck']

export const wrapUpNames = { daily: '오늘 정리', direction: '방향 점검' } as const

export type WrapUpKind = keyof typeof wrapUpNames

const dailyMessages: Record<string, string> = {
  created: '일지를 만들었어요.',
  updated: '일지를 새로 고쳤어요.',
  unchanged: '바뀐 게 없어요.',
}

export function dailyMessage(result: string): string {
  return dailyMessages[result] ?? '일지를 확인해 주세요.'
}

function projectPath(projectId: string, action: string): string {
  return `/api/projects/${encodeURIComponent(projectId)}/${action}`
}

export function useDailySummary() {
  return useMutation({
    mutationFn: (projectId: string) => apiPost<DailySummary>(projectPath(projectId, 'daily-summary')),
  })
}

export function useDirectionCheck() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (projectId: string) => apiPost<DirectionCheck>(projectPath(projectId, 'direction-check')),
    onSuccess: (_, projectId) =>
      Promise.all(
        [queryKeys.board(projectId), queryKeys.inbox(), queryKeys.projects()].map((queryKey) => client.invalidateQueries({ queryKey })),
      ),
  })
}
