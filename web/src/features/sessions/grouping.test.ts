import { groupSessions, readSessions } from './grouping'
import type { SessionSummary } from './types'
import { localTime, sessionAt } from '../../test/sessions'

const now = new Date(2026, 11, 30, 12)

const session = (overrides: Partial<SessionSummary> = {}): SessionSummary =>
  sessionAt(now, { id: 's1', startedAt: localTime(30, 8, 0), lastTool: null, ...overrides })

describe('groupSessions', () => {
  it('일하는 중, 확인이 필요한 세션, 오늘 끝남으로 나눈다', () => {
    const groups = groupSessions(
      [
        session({ id: 'working' }),
        session({ id: 'orphan', taskId: null, role: null, filesEditedWithoutTask: 4 }),
        session({ id: 'done', state: 'ended', endedAt: localTime(30, 8, 40) }),
      ],
      now,
    )

    expect(groups.working.map((s) => s.id)).toEqual(['working'])
    expect(groups.attention.map((s) => s.id)).toEqual(['orphan'])
    expect(groups.endedToday.map((s) => s.id)).toEqual(['done'])
  })

  it('업무 없이 파일을 고친 세션은 끝났어도 확인이 필요한 세션에만 들어간다', () => {
    const groups = groupSessions(
      [session({ id: 'orphan', state: 'ended', endedAt: localTime(30, 11, 15), taskId: null, filesEditedWithoutTask: 2 })],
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
    const groups = groupSessions([session({ state: 'ended', startedAt: localTime(29, 23, 0), endedAt: localTime(29, 23, 30) })], now)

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
    expect(readSessions({ sessions: [session()] })).toHaveLength(1)
  })
})
