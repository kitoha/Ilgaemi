import type { components } from '../../api/schema'
import { statusNames, type Tone } from '../../ui/taskStatus'
import { formatDuration } from '../sessions/format'

export type InboxTask = components['schemas']['TaskSummary']
export type InboxReport = components['schemas']['InboxResponse']
export type ProjectSummary = components['schemas']['ProjectSummary']

export function readInbox(data: unknown): InboxTask[] {
  const items = (data as Partial<InboxReport> | null | undefined)?.items
  return Array.isArray(items) ? items : []
}

export function readProjects(data: unknown): ProjectSummary[] {
  return Array.isArray(data)
    ? (data as ProjectSummary[]).filter((project) => typeof project?.id === 'string').map((project) => ({ ...project, counts: project.counts ?? {} }))
    : []
}

export function oldestFirst(tasks: readonly InboxTask[]): InboxTask[] {
  return [...tasks].sort((left, right) => (left.waitingSince ?? 0) - (right.waitingSince ?? 0))
}

const gradeBadges: Record<string, { label: string; tone: Tone }> = {
  verified: { label: '검사 통과', tone: 'done' },
  insufficient: { label: '근거 부족', tone: 'warn' },
  failed: { label: '검사 실패', tone: 'blocked' },
  none: { label: '검사 전', tone: 'neutral' },
}

export function gradeBadge(task: InboxTask): { label: string; tone: Tone } | null {
  if (task.state !== '리뷰 대기') {
    return null
  }
  return gradeBadges[task.grade ?? 'none'] ?? gradeBadges.none ?? null
}

const fallbackReasons: Record<string, string> = {
  '질문 있음': '개미가 답을 기다려요.',
  '막힘': '개미가 막혀서 멈췄어요.',
  '리뷰 대기': '판정을 기다려요.',
}

export function reasonLine(task: InboxTask): string {
  const summary = task.summary?.trim()
  return summary ? summary : (fallbackReasons[task.state] ?? '')
}

export function waitingLabel(task: InboxTask, now: Date): string | null {
  if (task.waitingSince === null || task.waitingSince === undefined) {
    return null
  }
  const minutes = Math.floor(Math.max(0, now.getTime() - task.waitingSince) / 60_000)
  return minutes < 1 ? '방금부터 기다림' : `${formatDuration(now.getTime() - task.waitingSince)} 기다림`
}

export function taskPath(task: Pick<InboxTask, 'projectId' | 'id'>): string {
  return `/projects/${encodeURIComponent(task.projectId)}/tasks/${encodeURIComponent(task.id)}`
}

export function projectCountLine(project: ProjectSummary): string {
  const count = (state: string) => project.counts[state] ?? 0
  const entries: [string, number][] = [
    [statusNames.progress, count('진행 중') + count('막힘')],
    [statusNames.review, count('리뷰 대기')],
    ['질문', count('질문 있음')],
    ['막힘', count('막힘')],
  ]
  return entries
    .filter(([, total]) => total > 0)
    .map(([name, total]) => `${name} ${total}`)
    .join(' · ')
}

export function doneCount(project: ProjectSummary): number {
  return project.counts['완료'] ?? 0
}
