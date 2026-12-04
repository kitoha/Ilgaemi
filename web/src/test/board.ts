import type { BoardTask } from '../features/board/columns'

export function boardTask(overrides: Partial<BoardTask> = {}): BoardTask {
  return { id: 'T01', projectId: 'ilgaemi', title: '제목', state: '할 일', role: '백엔드', docPath: 'd.md', deps: [], ...overrides }
}
