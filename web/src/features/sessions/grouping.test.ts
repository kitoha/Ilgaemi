import { groupSessions, readSessions } from './grouping'
import type { SessionSummary } from './types'

const now = new Date('2026-11-30T12:00:00+09:00')

function session(overrides: Partial<SessionSummary>): SessionSummary {
  return {
    id: 's1',
    projectId: 'ilgaemi',
    state: 'active',
    taskId: 'T31',
    taskTitle: 'ProcessRunner',
    role: '백엔드',
    branch: 'ilgaemi/T31',
    startedAt: '2026-11-30T10:00:00+09:00',
    lastEventAt: '2026-11-30T11:59:00+09:00',
    endedAt: null,
    elapsedMillis: 0,
    lastTool: null,
    filesEditedWithoutTask: 0,
    ...overrides,
  }
}

describe('groupSessions', () => {
  it('일하는 중, 확인이 필요한 세션, 오늘 끝남으로 나눈다', () => {
    const groups = groupSessions(
      [
        session({ id: 'working' }),
        session({ id: 'orphan', taskId: null, role: null, filesEditedWithoutTask: 4 }),
        session({ id: 'done', state: 'ended', endedAt: '2026-11-30T08:40:00+09:00' }),
      ],
      now,
    )

    expect(groups.working.map((s) => s.id)).toEqual(['working'])
    expect(groups.attention.map((s) => s.id)).toEqual(['orphan'])
    expect(groups.endedToday.map((s) => s.id)).toEqual(['done'])
  })

  it('업무 없이 파일을 고친 세션은 끝났어도 확인이 필요한 세션에만 들어간다', () => {
    const groups = groupSessions(
      [session({ id: 'orphan', state: 'ended', endedAt: '2026-11-30T11:15:00+09:00', taskId: null, filesEditedWithoutTask: 2 })],
      now,
    )

    expect(groups.attention.map((s) => s.id)).toEqual(['orphan'])
    expect(groups.endedToday).toEqual([])
  })

  it('업무 없이 파일을 고치지 않은 세션은 일하는 중에 둔다', () => {
    const groups = groupSessions([session({ id: 'idle', taskId: null, role: null })], now)

    expect(groups.working.map((s) => s.id)).toEqual(['idle'])
    expect(groups.attention).toEqual([])
  })

  it('어제 끝난 세션은 오늘 끝남에 넣지 않는다', () => {
    const groups = groupSessions([session({ state: 'ended', endedAt: '2026-11-29T23:30:00+09:00' })], now)

    expect(groups.endedToday).toEqual([])
  })

  it('서버가 준 순서를 묶음 안에서 그대로 둔다', () => {
    const groups = groupSessions([session({ id: 'b' }), session({ id: 'a' })], now)

    expect(groups.working.map((s) => s.id)).toEqual(['b', 'a'])
  })
})

describe('readSessions', () => {
  it('모양이 다른 응답은 빈 목록으로 읽는다', () => {
    expect(readSessions([])).toEqual([])
    expect(readSessions(undefined)).toEqual([])
    expect(readSessions({ sessions: [session({})] })).toHaveLength(1)
  })
})
