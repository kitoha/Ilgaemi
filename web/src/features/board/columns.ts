import type { components } from '../../api/schema'
import { mostSpecificStatus, statusNames } from '../../ui/taskStatus'

export type BoardTask = components['schemas']['TaskSummary']
export type TaskDetail = components['schemas']['TaskDetail']

export interface BoardData {
  tasks: BoardTask[]
  error: string | null
}

export type ColumnId = 'todo' | 'progress' | 'review' | 'done'

export interface ColumnDefinition {
  id: ColumnId
  title: string
  states: readonly string[]
}

export const columnDefinitions: readonly ColumnDefinition[] = [
  { id: 'todo', title: statusNames.todo, states: ['질문 있음', '선행 대기', '할 일'] },
  { id: 'progress', title: statusNames.progress, states: ['막힘', '진행 중'] },
  { id: 'review', title: statusNames.review, states: ['리뷰 대기'] },
  { id: 'done', title: statusNames.done, states: ['완료'] },
]

export const visiblePerColumn = 5

export function readBoard(data: unknown): BoardData {
  const board = data as { tasks?: unknown; error?: unknown } | null | undefined
  return {
    tasks: Array.isArray(board?.tasks) ? (board.tasks as BoardTask[]) : [],
    error: typeof board?.error === 'string' ? board.error : null,
  }
}

export interface Column {
  definition: ColumnDefinition
  tasks: BoardTask[]
}

function rank(definition: ColumnDefinition, task: BoardTask): number {
  const index = definition.states.indexOf(task.state)
  return index === -1 ? definition.states.length : index
}

export function groupColumns(tasks: readonly BoardTask[]): Column[] {
  return columnDefinitions.map((definition) => {
    const inColumn = tasks.filter((task) => definition.states.includes(task.state))
    const ordered =
      definition.id === 'done'
        ? [...inColumn].sort((left, right) => (right.waitingSince ?? 0) - (left.waitingSince ?? 0))
        : definition.id === 'review'
          ? [...inColumn].sort((left, right) => (left.waitingSince ?? 0) - (right.waitingSince ?? 0))
          : [...inColumn].sort((left, right) => rank(definition, left) - rank(definition, right))
    return { definition, tasks: ordered }
  })
}

const summaryStates = ['리뷰 대기', '질문 있음', '막힘'] as const

export function progressSummary(tasks: readonly BoardTask[]): string {
  const done = tasks.filter((task) => task.state === '완료').length
  const parts = [`${tasks.length}개 중 ${done}개 끝`]
  for (const state of summaryStates) {
    const count = tasks.filter((task) => task.state === state).length
    if (count > 0) {
      parts.push(`${mostSpecificStatus(state).label} ${count}`)
    }
  }
  return parts.join(' · ')
}

export function canDecideOnCard(task: BoardTask): boolean {
  return task.grade === 'verified' && task.approval != null && (task.approval.blockedReason ?? null) === null
}

export function blockedReason(task: BoardTask): string | null {
  const summary = task.summary?.trim()
  return summary ? summary : null
}

export function pendingDeps(task: BoardTask): BoardTask['deps'] {
  return task.deps.filter((dep) => dep.state !== '완료')
}

export function approvedLabel(at: number | null | undefined, now: Date): string | null {
  if (at === null || at === undefined) {
    return null
  }
  const when = new Date(at)
  const startOfDay = (date: Date) => new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime()
  const days = Math.round((startOfDay(now) - startOfDay(when)) / 86_400_000)
  if (days <= 0) {
    return `오늘 ${new Intl.DateTimeFormat('ko-KR', { hour: 'numeric', minute: '2-digit', hour12: true }).format(when)} 승인`
  }
  return days === 1 ? '어제 승인' : `${days}일 전 승인`
}
