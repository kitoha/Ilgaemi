export interface ToolActivity {
  tool: string
  target: string | null
  at: string
}

export type SessionTurn = 'working' | 'waiting'

export interface SessionSummary {
  id: string
  projectId: string
  state: 'active' | 'ended'
  taskId: string | null
  taskTitle: string | null
  role: string | null
  branch: string | null
  startedAt: string
  lastEventAt: string
  endedAt: string | null
  elapsedMillis: number
  lastTool: ToolActivity | null
  filesEditedWithoutTask: number
  turn: SessionTurn | null
}

export interface SessionList {
  sessions: SessionSummary[]
}
