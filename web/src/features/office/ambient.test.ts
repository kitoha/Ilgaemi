import { sessionAt } from '../../test/sessions'
import type { CharacterCode } from '../characters/roleCharacters'
import type { SessionSummary } from '../sessions/types'
import { advanceActors, breathOf, type AmbientEnv } from './ambient'
import { officeLayout } from './layout'
import { idleSeconds, isMoving, placeSessions, reconcileActors, type Actor } from './scene'

const now = new Date(2026, 11, 2, 10, 0)
const nowMs = now.getTime()

const session = (overrides: Partial<SessionSummary> = {}): SessionSummary => sessionAt(now, { id: 's1', lastTool: null, ...overrides })

function at(minutesAgo: number): string {
  return new Date(nowMs - minutesAgo * 60_000).toISOString()
}

function sequence(...values: number[]): () => number {
  let index = 0
  return () => values[index++ % values.length] as number
}

function env(overrides: Partial<AmbientEnv> = {}): AmbientEnv {
  return { layout: officeLayout, random: () => 0, now: nowMs, ambient: true, frozen: new Set(), ...overrides }
}

function seated(sessions: SessionSummary[], character?: CharacterCode): Actor[] {
  const placements = placeSessions(sessions, [], ['ilgaemi'], officeLayout, now, character === undefined ? [] : [{ projectId: 'ilgaemi', role: '백엔드', character, chosen: true, pending: false }])
  return reconcileActors([], placements, officeLayout, true)
}

function run(actors: Actor[], seconds: number, environment: AmbientEnv, step = 0.125): Actor[] {
  let current = actors
  for (let elapsed = 0; elapsed < seconds; elapsed += step) {
    current = advanceActors(current, step, environment)
  }
  return current
}

describe('숨쉬기', () => {
  it('1초 안팎으로 0과 1 사이를 오가고 박자에 따라 시작이 다르다', () => {
    const offsets = Array.from({ length: 40 }, (_, index) => breathOf(index * 0.2, 0))
    expect(new Set(offsets)).toEqual(new Set([0, 1]))
    expect(breathOf(0.5, 0)).not.toBe(breathOf(0.5, 0.5))
  })

  it('서 있는 캐릭터는 시간이 가면 오르내리고 박자가 다른 캐릭터와 같이 움직이지 않는다', () => {
    const actors = seated([session({ id: 'a' }), session({ id: 'b' })])
    const samples: [number, number][] = []
    let current = actors
    for (let index = 0; index < 60; index += 1) {
      current = advanceActors(current, 0.125, env())
      samples.push([current[0]?.breath ?? 0, current[1]?.breath ?? 0])
    }
    expect(new Set(samples.map(([first]) => first))).toEqual(new Set([0, 1]))
    expect(samples.some(([first, second]) => first !== second)).toBe(true)
  })

  it('움직임을 줄이면 숨쉬기도 시간도 흐르지 않는다', () => {
    const [actor] = run(seated([session()]), 10, env({ ambient: false }))
    expect([actor?.breath, actor?.age]).toEqual([0, 0])
  })
})

describe('두리번', () => {
  it('5~15초 사이에 방향을 바꾸고 고양이는 좌우로만 본다', () => {
    const actors = seated([session()])
    const early = run(actors, 4, env({ random: sequence(0, 0.9) }))
    expect(early[0]?.gaze).toBeNull()
    const later = run(early, 12, env({ random: sequence(0.99) }))
    expect(later[0]?.gaze).toBe('right')
  })

  it('다음 두리번 간격은 5초에서 15초 사이다', () => {
    const due = seated([session()]).map((actor) => ({ ...actor, lookIn: 0.05 }))
    const [short] = advanceActors(due, 0.1, env({ random: () => 0 }))
    const [long] = advanceActors(due, 0.1, env({ random: () => 0.999 }))
    expect(short?.lookIn).toBe(5)
    expect(long?.lookIn).toBeCloseTo(14.99, 1)
  })

  it('앉아서 일하는 펭귄은 그림이 하나뿐이라 두리번하지 않는다', () => {
    const sitting = run(seated([session()], 'penguin'), 30, env({ random: sequence(0.3) }))
    expect(sitting[0]?.gaze).toBeNull()
  })

  it.each(['cat', 'shiba', 'penguin'] as const)('서 있는 %s는 위아래도 본다', (character) => {
    const placements = placeSessions([session({ state: 'ended', endedAt: at(30) })], [], ['ilgaemi'], officeLayout, now, [
      { projectId: 'ilgaemi', role: '백엔드', character, chosen: true, pending: false },
    ])
    const resting = reconcileActors([], placements, officeLayout, true).map((actor) => ({ ...actor, lookIn: 0.05, wanderIn: 100 }))
    const [up] = advanceActors(resting, 0.1, env({ random: () => 0 }))
    const [down] = advanceActors(resting, 0.1, env({ random: () => 0.3 }))
    expect([up?.gaze, down?.gaze]).toEqual(['up', 'down'])
  })
})

describe('어슬렁', () => {
  const lounge = officeLayout.rooms.find((room) => room.kind === 'lounge')
  const spots = (lounge?.wander ?? []).map((spot) => [Math.round(((lounge?.x ?? 0) + spot.x) * 48), Math.round(((lounge?.y ?? 0) + spot.y) * 48)])

  function resting(count = 1): Actor[] {
    const sessions = Array.from({ length: count }, (_, index) => session({ id: `r${index}`, state: 'ended', endedAt: at(30), startedAt: at(100 - index) }))
    const placements = placeSessions(sessions, [], ['ilgaemi'], officeLayout, now)
    return reconcileActors([], placements, officeLayout, true)
  }

  it('휴게실 캐릭터는 20~40초 뒤 정해 둔 지점으로 걸어가 머문다', () => {
    const waiting = run(resting(), 19, env())
    expect(isMoving(waiting[0] as Actor)).toBe(false)
    const walking = run(waiting, 22, env(), 0.05)
    expect(walking[0]?.away).toBe(true)
    const arrived = run(walking, 20, env(), 0.05)
    expect(isMoving(arrived[0] as Actor)).toBe(false)
    expect(spots).toContainEqual([arrived[0]?.x, arrived[0]?.y])
  })

  it('두 캐릭터가 같은 지점에 겹쳐 서지 않는다', () => {
    let current = resting(3)
    for (let index = 0; index < 4000; index += 1) {
      current = advanceActors(current, 0.1, env({ random: sequence(0.1, 0.5, 0.9, 0.3, 0.7) }))
      const settled = current.filter((actor) => !isMoving(actor) && actor.away)
      const keys = settled.map((actor) => `${actor.x},${actor.y}`)
      expect(new Set(keys).size).toBe(keys.length)
    }
  })

  const workspace = officeLayout.rooms[0]
  const workspaceSpots = (workspace?.wander ?? []).map((spot) => [Math.round(((workspace?.x ?? 0) + spot.x) * 48), Math.round(((workspace?.y ?? 0) + spot.y) * 48)])

  it('일하는 세션은 3분 넘게 활동이 없으면 일어나 방 안 지점으로 간다', () => {
    const active = seated([session({ lastEventAt: at(2) })])
    const stillSitting = run(active, 5, env({ now: nowMs }))
    expect(stillSitting[0]?.away).toBe(false)
    const idleMs = nowMs + (idleSeconds - 100) * 1000
    const standing = run(active, 0.2, env({ now: idleMs }))
    expect(standing[0]?.away).toBe(true)
    expect(isMoving(standing[0] as Actor)).toBe(true)
    const wandered = run(standing, 10, env({ now: idleMs }), 0.05)
    expect(isMoving(wandered[0] as Actor)).toBe(false)
    expect(workspaceSpots).toContainEqual([wandered[0]?.x, wandered[0]?.y])
  })

  it('활동이 없는 동안에는 돌아다니기만 하고 자리로 돌아가 앉았다 다시 일어나지 않는다', () => {
    let current = run(seated([session({ lastEventAt: at(5) })]), 1, env(), 0.05)
    expect(current[0]?.away).toBe(true)
    const seat = current[0]?.seat
    for (let index = 0; index < 20000; index += 1) {
      current = advanceActors(current, 0.05, env({ random: sequence(0, 0.99, 0.5, 0.2, 0.8) }))
      expect(current[0]?.x === seat?.x && current[0]?.y === seat?.y).toBe(false)
      expect(current[0]?.away).toBe(true)
    }
  })

  it('활동이 다시 오면 자리로 걸어 돌아와 앉는다', () => {
    const active = seated([session({ lastEventAt: at(5) })])
    const away = run(active, 12, env(), 0.05)
    expect(away[0]?.away).toBe(true)
    const seat = away[0]?.seat
    const fresh = away.map((actor) => ({ ...actor, lastActivityAt: nowMs - 1000 }))
    const home = run(fresh, 20, env(), 0.05)
    expect([home[0]?.x, home[0]?.y]).toEqual([seat?.x, seat?.y])
    expect(home[0]?.away).toBe(false)
  })

  it('새 데이터가 와도 일어나 있는 세션을 자리로 되돌리지 않는다', () => {
    const active = seated([session({ lastEventAt: at(5) })])
    const away = run(active, 12, env(), 0.05)
    const settled = run(away, 20, env(), 0.05)
    const placements = placeSessions([session({ lastEventAt: at(5) })], [], ['ilgaemi'], officeLayout, now)
    const [kept] = reconcileActors(settled, placements, officeLayout, false)
    expect(kept?.away).toBe(true)
    expect([kept?.x, kept?.y]).toEqual([settled[0]?.x, settled[0]?.y])
    expect(kept && isMoving(kept)).toBe(false)
  })

  it('움직임을 줄이는 설정으로 바뀌면 일어난 세션도 바로 자리에 앉는다', () => {
    const away = run(seated([session({ lastEventAt: at(5) })]), 30, env(), 0.05)
    const placements = placeSessions([session({ lastEventAt: at(5) })], [], ['ilgaemi'], officeLayout, now)
    const [seatedAgain] = reconcileActors(away, placements, officeLayout, true)
    expect([seatedAgain?.x, seatedAgain?.y]).toEqual([placements[0]?.seat.x, placements[0]?.seat.y])
    expect(seatedAgain?.away).toBe(false)
    expect(seatedAgain?.breath).toBe(0)
  })
})

describe('일시정지', () => {
  it('얼린 캐릭터는 숨쉬기·두리번·어슬렁 모두 그대로다', () => {
    const actors = seated([session({ lastEventAt: at(10) })])
    const frozen = run(actors, 60, env({ frozen: new Set(['s1']) }))
    expect(frozen[0]).toEqual(actors[0])
  })
})
