import { useQuery } from '@tanstack/react-query'
import type { SessionList } from '../features/sessions/types'
import { apiGet } from './client'

export const queryKeys = {
  inbox: () => ['inbox'] as const,
  projects: () => ['projects'] as const,
  board: (projectId: string) => ['board', projectId] as const,
  task: (taskId: string) => ['task', taskId] as const,
  taskFiles: (taskId: string) => ['task-files', taskId] as const,
  taskDiff: (taskId: string, path: string) => ['task-diff', taskId, path] as const,
  sessions: () => ['sessions'] as const,
}

export type QueryKey = readonly unknown[]

export const queryOptions = {
  inbox: () => ({
    queryKey: queryKeys.inbox(),
    queryFn: ({ signal }: { signal: AbortSignal }) => apiGet<unknown>('/api/inbox', undefined, signal),
  }),
  projects: () => ({
    queryKey: queryKeys.projects(),
    queryFn: ({ signal }: { signal: AbortSignal }) => apiGet<unknown>('/api/projects', undefined, signal),
  }),
  board: (projectId: string) => ({
    queryKey: queryKeys.board(projectId),
    queryFn: ({ signal }: { signal: AbortSignal }) =>
      apiGet<unknown>(`/api/projects/${encodeURIComponent(projectId)}/tasks`, undefined, signal),
  }),
  task: (taskId: string) => ({
    queryKey: queryKeys.task(taskId),
    queryFn: ({ signal }: { signal: AbortSignal }) =>
      apiGet<unknown>(`/api/tasks/${encodeURIComponent(taskId)}`, undefined, signal),
  }),
  taskFiles: (taskId: string) => ({
    queryKey: queryKeys.taskFiles(taskId),
    queryFn: ({ signal }: { signal: AbortSignal }) =>
      apiGet<unknown>(`/api/tasks/${encodeURIComponent(taskId)}/files`, undefined, signal),
  }),
  taskDiff: (taskId: string, path: string) => ({
    queryKey: queryKeys.taskDiff(taskId, path),
    queryFn: ({ signal }: { signal: AbortSignal }) =>
      apiGet<unknown>(`/api/tasks/${encodeURIComponent(taskId)}/files/diff`, { path }, signal),
  }),
  sessions: () => ({
    queryKey: queryKeys.sessions(),
    queryFn: ({ signal }: { signal: AbortSignal }) => apiGet<SessionList>('/api/sessions', undefined, signal),
  }),
}

export const useInbox = () => useQuery(queryOptions.inbox())
export const useProjects = () => useQuery(queryOptions.projects())
export const useBoard = (projectId: string) => useQuery(queryOptions.board(projectId))
export const useTask = (taskId: string) => useQuery(queryOptions.task(taskId))
export const useTaskFiles = (taskId: string) => useQuery(queryOptions.taskFiles(taskId))
export const useTaskDiff = (taskId: string, path: string) => useQuery(queryOptions.taskDiff(taskId, path))
export const useSessions = () => useQuery(queryOptions.sessions())
