import { useQuery } from '@tanstack/react-query'
import type { ActivityList } from '../features/activity/activity'
import type { TaskDetail } from '../features/board/columns'
import type { VerdictCard } from '../features/verdict/verdict'
import type { FileDiff, TaskFileList } from '../features/task/evidence/types'
import type { InboxReport, ProjectSummary } from '../features/home/inbox'
import type { SessionList } from '../features/sessions/types'
import { apiGet, apiPost } from './client'

export const queryKeys = {
  inbox: () => ['inbox'] as const,
  projects: () => ['projects'] as const,
  board: (projectId: string) => ['board', projectId] as const,
  historyOf: (projectId: string) => ['history', projectId] as const,
  history: (projectId: string, filter: string) => ['history', projectId, filter] as const,
  task: (taskId: string, projectId?: string) =>
    projectId === undefined ? (['task', taskId] as const) : (['task', taskId, projectId] as const),
  activities: (projectId: string) => ['activities', projectId] as const,
  verdictCard: (taskId: string, projectId: string) => ['task', taskId, projectId, 'verdict-card'] as const,
  taskFiles: (taskId: string) => ['task-files', taskId] as const,
  taskDiff: (taskId: string, path: string) => ['task-diff', taskId, path] as const,
  sessions: () => ['sessions'] as const,
  roleCharacters: () => ['role-characters'] as const,
  setup: () => ['setup'] as const,
}

export type QueryKey = readonly unknown[]

export const queryOptions = {
  inbox: () => ({
    queryKey: queryKeys.inbox(),
    queryFn: ({ signal }: { signal: AbortSignal }) => apiGet<InboxReport>('/api/inbox', undefined, signal),
  }),
  projects: () => ({
    queryKey: queryKeys.projects(),
    queryFn: ({ signal }: { signal: AbortSignal }) => apiGet<ProjectSummary[]>('/api/projects', undefined, signal),
  }),
  board: (projectId: string) => ({
    queryKey: queryKeys.board(projectId),
    queryFn: ({ signal }: { signal: AbortSignal }) =>
      apiGet<unknown>(`/api/projects/${encodeURIComponent(projectId)}/tasks`, undefined, signal),
  }),
  history: (projectId: string, filter: string, days: number) => ({
    queryKey: queryKeys.history(projectId, filter),
    queryFn: ({ signal }: { signal: AbortSignal }) =>
      apiGet<unknown>(`/api/projects/${encodeURIComponent(projectId)}/history`, { filter, days }, signal),
  }),
  task: (taskId: string, projectId?: string) => ({
    queryKey: queryKeys.task(taskId, projectId),
    queryFn: ({ signal }: { signal: AbortSignal }) =>
      apiGet<TaskDetail>(`/api/tasks/${encodeURIComponent(taskId)}`, projectId === undefined ? undefined : { project: projectId }, signal),
  }),
  taskFiles: (taskId: string, projectId?: string) => ({
    queryKey: queryKeys.taskFiles(taskId),
    queryFn: ({ signal }: { signal: AbortSignal }) =>
      apiGet<TaskFileList>(`/api/tasks/${encodeURIComponent(taskId)}/files`, projectId === undefined ? undefined : { project: projectId }, signal),
  }),
  taskDiff: (taskId: string, path: string, projectId?: string) => ({
    queryKey: queryKeys.taskDiff(taskId, path),
    queryFn: ({ signal }: { signal: AbortSignal }) =>
      apiGet<FileDiff>(`/api/tasks/${encodeURIComponent(taskId)}/files/diff`, projectId === undefined ? { path } : { path, project: projectId }, signal),
  }),
  activities: (projectId: string, limit: number) => ({
    queryKey: queryKeys.activities(projectId),
    queryFn: ({ signal }: { signal: AbortSignal }) =>
      apiGet<ActivityList>(`/api/projects/${encodeURIComponent(projectId)}/activities`, { limit }, signal),
  }),
  verdictCard: (taskId: string, projectId: string) => ({
    queryKey: queryKeys.verdictCard(taskId, projectId),
    queryFn: ({ signal }: { signal: AbortSignal }) =>
      apiGet<VerdictCard>(`/api/tasks/${encodeURIComponent(taskId)}/verdict-card`, { project: projectId }, signal),
  }),
  sessions: () => ({
    queryKey: queryKeys.sessions(),
    queryFn: ({ signal }: { signal: AbortSignal }) => apiGet<SessionList>('/api/sessions', undefined, signal),
  }),
  roleCharacters: () => ({
    queryKey: queryKeys.roleCharacters(),
    queryFn: ({ signal }: { signal: AbortSignal }) => apiGet<unknown>('/api/role-characters', undefined, signal),
  }),
  setup: () => ({
    queryKey: queryKeys.setup(),
    queryFn: ({ signal }: { signal: AbortSignal }) => apiGet<SetupReport>('/api/setup', undefined, signal),
  }),
}

export interface SetupReport {
  daemon: { url: string; port: number }
  config: { path: string; error: string | null; restartRequired: string[] }
  projects: { name: string; root: string; vault: string; problems: string[] }[]
  hooks: { settingsPath: string; installed: boolean; missingEvents: string[]; error: string | null }
}

export interface InstallHooksResult {
  settingsPath: string
  backupPath: string | null
  added: string[]
  updated: string[]
}

export const reverifyTask = (taskId: string, projectId: string) =>
  apiPost<void>(`/api/tasks/${encodeURIComponent(taskId)}/verify?project=${encodeURIComponent(projectId)}`)

export const installHooks = () => apiPost<InstallHooksResult>('/api/admin/install-hooks')

export const useInbox = () => useQuery(queryOptions.inbox())
export const useProjects = () => useQuery(queryOptions.projects())
export const useBoard = (projectId: string) => useQuery(queryOptions.board(projectId))
export const useHistory = (projectId: string, filter: string, days: number) => useQuery(queryOptions.history(projectId, filter, days))
export const useTask = (taskId: string, projectId?: string) => useQuery(queryOptions.task(taskId, projectId))
export const useTaskFiles = (taskId: string, projectId?: string) => useQuery(queryOptions.taskFiles(taskId, projectId))
export const useTaskDiff = (taskId: string, path: string, projectId?: string) => useQuery(queryOptions.taskDiff(taskId, path, projectId))
export const useSessions = () => useQuery(queryOptions.sessions())
export const useSetup = () => useQuery(queryOptions.setup())
