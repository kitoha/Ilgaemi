import type { TaskDetail } from '../features/board/columns'

export type TaskDetailOverrides = Partial<Omit<TaskDetail, 'task'>> & {
  state?: string
  grade?: string | null
  task?: Partial<TaskDetail['task']>
}

export function taskDetail(overrides: TaskDetailOverrides = {}): TaskDetail {
  const { state = '리뷰 대기', grade = 'verified', task, ...rest } = overrides
  const approval = state === '리뷰 대기' ? { blockedReason: null, newTestBaseline: null } : null
  return {
    task: { approval, projectId: 'ilgaemi', id: 'T09', title: '훅 수신', state, role: '백엔드', docPath: 'vault/업무/T09-훅-수신.md', deps: [], grade, ...task },
    body: '',
    waitingTasks: [],
    transitions: [],
    verifications: [],
    tree: { verified: '3f9a1c2d', current: '3f9a1c2d', same: true },
    ...rest,
  } as TaskDetail
}
