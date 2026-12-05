export type Tone = 'question' | 'blocked' | 'review' | 'warn' | 'done' | 'neutral'

export interface StatusBadge {
  label: string
  tone: Tone
}

export interface TaskStatus {
  name: string
  tone: Tone
  badge: StatusBadge | null
}

export const statusNames = { todo: '할 일', progress: '하는 중', review: '판정 대기', done: '끝' } as const

const statuses: Record<string, TaskStatus> = {
  '할 일': { name: statusNames.todo, tone: 'neutral', badge: null },
  '선행 대기': { name: statusNames.todo, tone: 'neutral', badge: { label: '대기', tone: 'neutral' } },
  '질문 있음': { name: statusNames.todo, tone: 'neutral', badge: { label: '질문', tone: 'question' } },
  '진행 중': { name: statusNames.progress, tone: 'neutral', badge: null },
  '막힘': { name: statusNames.progress, tone: 'neutral', badge: { label: '막힘', tone: 'blocked' } },
  '리뷰 대기': { name: statusNames.review, tone: 'review', badge: null },
  '완료': { name: statusNames.done, tone: 'done', badge: null },
}

export function taskStatus(state: string): TaskStatus {
  return statuses[state] ?? { name: state, tone: 'neutral', badge: null }
}

export function mostSpecificStatus(state: string): StatusBadge {
  const status = taskStatus(state)
  return status.badge ?? { label: status.name, tone: status.tone }
}
