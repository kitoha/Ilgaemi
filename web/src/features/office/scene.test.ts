import type { InboxTask } from '../home/inbox'
import { localTime, sessionAt } from '../../test/sessions'
import type { SessionSummary } from '../sessions/types'
import type { RoleCharacter } from '../characters/roleCharacters'
import { spriteFor } from './characters'
import { officeLayout } from './layout'
import { isMoving, phaseOf, placeSessions, planPath, reconcileActors, stepActor, type Actor } from './scene'

const now = new Date(2026, 11, 2, 10, 0)
const session = (overrides: Partial<SessionSummary> = {}): SessionSummary => sessionAt(now, overrides)

function inboxTask(overrides: Partial<InboxTask>): InboxTask {
  return { projectId: 'ilgaemi', id: 'T09', title: 't', state: '질문 있음', role: null, docPath: 'd', deps: [], ...overrides } as InboxTask
}

const projects = ['ilgaemi', 'p2']

describe('세션 배치', () => {
  it('일하는 세션은 프로젝트의 업무 공간에, 오늘 끝난 세션은 휴게실에 앉는다', () => {
    const placements = placeSessions(
      [session({ id: 'a' }), session({ id: 'b', projectId: 'p2' }), session({ id: 'c', state: 'ended', endedAt: localTime(2, 9, 30) })],
      [],
      projects,
      officeLayout,
      now,
    )

    expect(placements.map((placement) => [placement.id, placement.roomId, placement.working])).toEqual([
      ['a', 'workspace-1', true],
      ['b', 'workspace-2', true],
      ['c', 'lounge', false],
    ])
  })

  it('같은 방의 세션은 시작 순서대로 다른 자리를 차지한다', () => {
    const placements = placeSessions(
      [session({ id: 'late', startedAt: localTime(2, 9, 30) }), session({ id: 'early', startedAt: localTime(2, 9, 0) })],
      [],
      projects,
      officeLayout,
      now,
    )

    expect(placements.map((placement) => placement.id)).toEqual(['early', 'late'])
    expect(placements[0]?.seat).not.toEqual(placements[1]?.seat)
  })

  it('어제 끝난 세션과 방이 없는 프로젝트의 세션은 그리지 않는다', () => {
    const placements = placeSessions(
      [session({ id: 'old', state: 'ended', startedAt: localTime(1, 19, 0), endedAt: localTime(1, 20, 0), lastEventAt: localTime(2, 9, 0) }), session({ id: 'x', projectId: 'p9' })],
      [],
      projects,
      officeLayout,
      now,
    )

    expect(placements).toEqual([])
  })

  it('업무에 연결되지 않은 세션은 출근한 개미가 아니라서 그리지 않는다', () => {
    const placements = placeSessions(
      [session({ id: 'director', taskId: null, taskTitle: null, role: null }), session({ id: 'ant', taskId: 'T09' })],
      [],
      projects,
      officeLayout,
      now,
    )

    expect(placements.map((placement) => placement.id)).toEqual(['ant'])
  })

  it('자리보다 세션이 많으면 남는 세션은 그리지 않는다', () => {
    const many = Array.from({ length: 12 }, (_, index) => session({ id: `s${String(index).padStart(2, '0')}` }))

    expect(placeSessions(many, [], projects, officeLayout, now)).toHaveLength(6)
  })

  it('말풍선 문구는 마지막 도구와 업무를 담는다', () => {
    const [placement] = placeSessions(
      [session({ taskId: 'T09', taskTitle: 'hooks 수신', lastTool: { tool: 'Read', target: '/repo/docs/README.md', at: localTime(2, 9, 59) } })],
      [],
      projects,
      officeLayout,
      now,
    )

    expect(placement?.toolLine).toBe('Read · README.md')
    expect(placement?.taskLine).toBe('T09 hooks 수신')
  })

  it('디렉터를 기다리는 업무(질문 있음·리뷰 대기)의 세션만 느낌표가 붙는다', () => {
    const sessions = [
      session({ id: 'q', taskId: 'T09' }),
      session({ id: 'r', taskId: 'T11' }),
      session({ id: 'w', taskId: 'T12' }),
    ]
    const inbox = [inboxTask({ id: 'T09', state: '질문 있음' }), inboxTask({ id: 'T11', state: '리뷰 대기' }), inboxTask({ id: 'T12', state: '막힘' })]

    const placements = placeSessions(sessions, inbox, projects, officeLayout, now)

    expect(placements.map((placement) => [placement.id, placement.attention])).toEqual([
      ['q', true],
      ['r', true],
      ['w', false],
    ])
  })
})

describe('상태 넷', () => {
  const quietFor = (minutes: number) => {
    const at = new Date(now.getTime() - minutes * 60_000).toISOString()
    return { lastEventAt: at, lastTool: { tool: 'Edit', target: 'server/App.kt', at } }
  }
  const placeOne = (overrides: Partial<SessionSummary>, inbox: InboxTask[] = []) =>
    placeSessions([session({ taskId: 'T09', ...overrides })], inbox, projects, officeLayout, now)[0]

  it('턴이 일하는 중이면 일하는 중이고 말풍선에 마지막 도구를 보인다', () => {
    const placement = placeOne({ turn: 'working' })

    expect(placement?.status).toBe('working')
    expect(placement?.toolLine).toBe('Edit · ProcessRunner.kt')
  })

  it('턴이 끝났으면 내 차례이고 입력을 기다린다고 보인다', () => {
    const placement = placeOne({ turn: 'waiting', lastTool: { tool: 'Edit', target: 'vault/T09.md', at: localTime(2, 9, 59) } })

    expect(placement?.status).toBe('your-turn')
    expect(placement?.toolLine).toBe('내 차례 · 입력을 기다려요')
    expect(placement?.recording).toBe(false)
  })

  it('일하는 중인데 10분 넘게 소식이 없으면 오래 멈춤이다', () => {
    expect(placeOne({ turn: 'working', ...quietFor(10) })?.status).toBe('working')

    const stalled = placeOne({ turn: 'working', ...quietFor(11) })

    expect(stalled?.status).toBe('stalled')
    expect(stalled?.toolLine).toBe('10분째 소식이 없어요')
  })

  it('내 차례는 오래 지나도 오래 멈춤이 되지 않는다', () => {
    expect(placeOne({ turn: 'waiting', ...quietFor(60) })?.status).toBe('your-turn')
  })

  it('업무가 디렉터를 기다리면 턴과 관계없이 디렉터 기다림이 먼저다', () => {
    const inbox = [inboxTask({ id: 'T09', state: '질문 있음' })]

    const placement = placeOne({ turn: 'working', ...quietFor(30) }, inbox)

    expect(placement?.status).toBe('director')
    expect(placement?.attention).toBe(true)
    expect(placement?.toolLine).toBe('디렉터를 기다려요')
  })

  it('퇴근한 세션은 상태가 없고 퇴근했다고 보인다', () => {
    const placement = placeOne({ state: 'ended', endedAt: localTime(2, 9, 30), turn: null })

    expect(placement?.status).toBeNull()
    expect(placement?.toolLine).toBe('퇴근했어요')
  })
})

describe('캐릭터', () => {
  it('방 안 캐릭터는 저장된 역할 대응을 따르고 프로젝트가 다르면 따로 찾는다', () => {
    const stored: RoleCharacter[] = [
      { projectId: 'p1', role: '백엔드', character: 'shiba', chosen: true, pending: false },
      { projectId: 'p2', role: '백엔드', character: 'penguin', chosen: true, pending: false },
    ]
    const sessions = [session({ id: 'a', projectId: 'p1', role: '백엔드' }), session({ id: 'b', projectId: 'p2', role: '백엔드', startedAt: localTime(2, 9, 10) })]

    const placements = placeSessions(sessions, [], ['p1', 'p2'], officeLayout, now, stored)

    expect(placements.map((placement) => [placement.id, placement.character])).toEqual([
      ['a', 'shiba'],
      ['b', 'penguin'],
    ])
  })

  it('저장된 대응이 없거나 역할이 없으면 고양이로 그린다', () => {
    const placements = placeSessions([session({ id: 'a', role: '문서' }), session({ id: 'b', role: null })], [], ['ilgaemi'], officeLayout, now, [])

    expect(placements.map((placement) => placement.character)).toEqual(['cat', 'cat'])
  })

  it.each(['cat', 'shiba', 'penguin'] as const)('%s는 걷는 방향의 프레임을 [0,1,0,2] 순서로 걷고 뒤집지 않는다', (character) => {
    for (const facing of ['down', 'up', 'left', 'right'] as const) {
      const sprites = [0, 1, 2, 3].map((clock) => spriteFor({ character, facing, moving: true, working: false, clock }))
      expect(sprites.map((sprite) => sprite.name)).toEqual([`${character}_${facing}_idle`, `${character}_${facing}_walk_1`, `${character}_${facing}_idle`, `${character}_${facing}_walk_2`])
      expect(sprites.every((sprite) => !sprite.flip && sprite.bounce === 0)).toBe(true)
    }
  })

  it('서서 두리번하면 그 방향 대기 그림을 쓴다', () => {
    expect(spriteFor({ character: 'cat', facing: 'down', moving: false, working: false, clock: 0, gaze: 'right' })).toMatchObject({ name: 'cat_right_idle', flip: false })
    expect(spriteFor({ character: 'shiba', facing: 'down', moving: false, working: false, clock: 0, gaze: 'up' })).toMatchObject({ name: 'shiba_up_idle', flip: false })
    expect(spriteFor({ character: 'penguin', facing: 'down', moving: false, working: false, clock: 0, gaze: 'left' })).toMatchObject({ name: 'penguin_left_idle', flip: false })
  })

  it('앉아서 일하며 두리번하면 고양이·시바는 작업 포즈를 오른쪽일 때 뒤집고 펭귄은 그대로다', () => {
    expect(spriteFor({ character: 'cat', facing: 'down', moving: false, working: true, clock: 0, gaze: 'right' })).toMatchObject({ name: 'cat_work', flip: true })
    expect(spriteFor({ character: 'shiba', facing: 'down', moving: false, working: true, clock: 0, gaze: 'left' })).toMatchObject({ name: 'shiba_work', flip: false })
    expect(spriteFor({ character: 'penguin', facing: 'down', moving: false, working: true, clock: 0, gaze: 'up' })).toMatchObject({ name: 'penguin_work', flip: false })
  })

  it('앉아 있을 때 일하는 중이면 작업 포즈, 쉬는 중이면 대기 포즈다', () => {
    expect(spriteFor({ character: 'cat', facing: 'down', moving: false, working: true, clock: 0 }).name).toBe('cat_work')
    expect(spriteFor({ character: 'shiba', facing: 'down', moving: false, working: false, clock: 0 }).name).toBe('shiba_idle')
    expect(spriteFor({ character: 'penguin', facing: 'down', moving: false, working: true, clock: 0 }).name).toBe('penguin_work')
  })
})

describe('이동', () => {
  const [workspace, , , lounge] = officeLayout.rooms

  it('새 세션은 방 입구에서 나타나 자리까지 걸어간다', () => {
    const placements = placeSessions([session({ id: 's1' })], [], projects, officeLayout, now)
    const [actor] = reconcileActors([], placements, officeLayout, false)

    expect(actor && isMoving(actor)).toBe(true)
    let walker = actor as Actor
    for (let index = 0; index < 400 && isMoving(walker); index += 1) {
      walker = stepActor(walker, 0.1)
    }
    expect([walker.x, walker.y]).toEqual([placements[0]?.seat.x, placements[0]?.seat.y])
    expect(isMoving(walker)).toBe(false)
  })

  it('움직임을 줄이는 설정이면 바로 자리에 앉는다', () => {
    const placements = placeSessions([session({ id: 's1' })], [], projects, officeLayout, now)
    const [actor] = reconcileActors([], placements, officeLayout, true)

    expect(actor && isMoving(actor)).toBe(false)
    expect([actor?.x, actor?.y]).toEqual([placements[0]?.seat.x, placements[0]?.seat.y])
  })

  it('퇴근하면 책상에서 복도를 지나 휴게실 자리로 걸어간다', () => {
    const working = placeSessions([session({ id: 's1' })], [], projects, officeLayout, now)
    const [sitting] = reconcileActors([], working, officeLayout, true)
    const ended = placeSessions([session({ id: 's1', state: 'ended', endedAt: localTime(2, 9, 50) })], [], projects, officeLayout, now)

    const [leaving] = reconcileActors([sitting as Actor], ended, officeLayout, false)

    expect(leaving?.roomId).toBe('lounge')
    expect(leaving && isMoving(leaving)).toBe(true)
    const corridorY = 9 * 48
    expect(leaving?.path.some((point) => point.y === corridorY)).toBe(true)
    let walker = leaving as Actor
    for (let index = 0; index < 1000 && isMoving(walker); index += 1) {
      walker = stepActor(walker, 0.1)
    }
    expect([walker.x, walker.y]).toEqual([ended[0]?.seat.x, ended[0]?.seat.y])
  })

  it('걷는 방향이 바뀌면 바라보는 방향도 바뀌고 서면 걸음 시계가 멈춘다', () => {
    const actor = { id: 'a', x: 0, y: 0, facing: 'down', path: [{ x: 10, y: 0 }, { x: 10, y: 10 }], clock: 0 } as Actor
    const first = stepActor(actor, 0.05)
    expect(first.facing).toBe('right')
    expect(first.clock).toBeGreaterThan(0)
    const done = stepActor(first, 5)
    expect(done.facing).toBe('down')
    expect([done.x, done.y]).toEqual([10, 10])
    expect(done.clock).toBe(0)
  })

  it('얼린 프로젝트의 세션은 새 목적지로 움직이지 않는다', () => {
    const working = placeSessions([session({ id: 's1' })], [], projects, officeLayout, now)
    const [sitting] = reconcileActors([], working, officeLayout, true)
    const ended = placeSessions([session({ id: 's1', state: 'ended', endedAt: localTime(2, 9, 50) })], [], projects, officeLayout, now)

    const [held] = reconcileActors([sitting as Actor], ended, officeLayout, false, new Set(['s1']))

    expect(held?.roomId).toBe('workspace-1')
    expect(held && isMoving(held)).toBe(false)
  })

  it('방 안에서 자리를 옮길 때는 방을 나가지 않는다', () => {
    const seat = { x: workspace ? 100 : 0, y: workspace ? 200 : 0 }
    const path = planPath({ x: 150, y: 250 }, workspace ?? null, workspace as NonNullable<typeof workspace>, seat, officeLayout)
    expect(path.at(-1)).toEqual(seat)
    expect(lounge).toBeDefined()
    expect(path.length).toBeLessThanOrEqual(2)
  })
})

describe('기록 중 표시', () => {
  const edit = (tool: string, target: string | null) => session({ lastTool: { tool, target, at: localTime(2, 9, 59) } })

  it('Edit·Write·MultiEdit로 .md 파일을 고치면 기록 중이다', () => {
    for (const tool of ['Edit', 'Write', 'MultiEdit']) {
      const [placement] = placeSessions([edit(tool, '/repo/vault/업무/T63.md')], [], projects, officeLayout, now)
      expect(placement?.recording, tool).toBe(true)
      expect(placement?.toolLine, tool).toBe('기록 중 · T63.md')
    }
  })

  it('대소문자가 달라도 .md이면 기록 중이다', () => {
    const [placement] = placeSessions([edit('Write', '/repo/README.MD')], [], projects, officeLayout, now)
    expect(placement?.toolLine).toBe('기록 중 · README.MD')
  })

  it('.md가 아니거나 읽기만 하거나 대상이 없으면 기록 중이 아니다', () => {
    const placements = placeSessions(
      [
        { ...edit('Edit', '/repo/App.kt'), id: 'a' },
        { ...edit('Read', '/repo/README.md'), id: 'b' },
        { ...edit('Write', null), id: 'c' },
      ],
      [],
      projects,
      officeLayout,
      now,
    )
    expect(placements.map((placement) => placement.recording)).toEqual([false, false, false])
    expect(placements.map((placement) => placement.toolLine)).toEqual(['Edit · App.kt', 'Read · README.md', 'Write'])
  })

  it('퇴근한 세션은 기록 중이 아니다', () => {
    const [placement] = placeSessions([{ ...edit('Write', '/repo/a.md'), state: 'ended', endedAt: localTime(2, 9, 59) }], [], projects, officeLayout, now)
    expect(placement?.recording).toBe(false)
    expect(placement?.toolLine).toBe('퇴근했어요')
  })

  it('마지막 활동 시각은 이벤트와 마지막 도구 중 늦은 쪽이다', () => {
    const [placement] = placeSessions([session({ lastEventAt: localTime(2, 9, 30), lastTool: { tool: 'Bash', target: 'ls', at: localTime(2, 9, 40) } })], [], projects, officeLayout, now)
    expect(placement?.lastActivityAt).toBe(new Date(2026, 11, 2, 9, 40).getTime())
  })
})

describe('박자', () => {
  it('같은 id는 같은 박자이고 id가 다르면 박자가 흩어진다', () => {
    expect(phaseOf('a')).toBe(phaseOf('a'))
    const phases = new Set(['s1', 's2', 's3', 's4', 's5'].map((id) => phaseOf(id).toFixed(3)))
    expect(phases.size).toBe(5)
    for (const id of ['s1', 'x', '11111111-aaaa']) {
      expect(phaseOf(id)).toBeGreaterThanOrEqual(0)
      expect(phaseOf(id)).toBeLessThan(1)
    }
  })
})
