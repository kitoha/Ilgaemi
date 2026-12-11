import type { InboxTask } from '../home/inbox'
import type { SessionSummary } from '../sessions/types'
import { characterOf, type RoleCharacter } from '../characters/roleCharacters'
import type { Character, Facing } from './characters'
import { roomForProject, type OfficeLayout, type Room } from './layout'

export interface Point {
  x: number
  y: number
}

export interface Placement {
  id: string
  projectId: string
  role: string | null
  character: Character
  roomId: string
  seat: Point
  working: boolean
  status: OfficeStatus | null
  attention: boolean
  toolLine: string
  taskLine: string
  lastActivityAt: number
  recording: boolean
}

export type OfficeStatus = 'director' | 'stalled' | 'working' | 'your-turn'

export interface Actor {
  id: string
  projectId: string
  role: string | null
  character: Character
  roomId: string
  x: number
  y: number
  facing: Facing
  path: Point[]
  working: boolean
  status: OfficeStatus | null
  attention: boolean
  toolLine: string
  taskLine: string
  clock: number
  seat: Point
  lastActivityAt: number
  recording: boolean
  phase: number
  age: number
  breath: 0 | 1
  gaze: Facing | null
  lookIn: number
  wanderIn: number
  away: boolean
}

export const walkSpeed = 90
export const idleSeconds = 180
export const stalledAfterMillis = 10 * 60_000
export const lookRange = { min: 5, span: 10 }
export const wanderRange = { min: 20, span: 20 }

export function firstLookDelay(phase: number): number {
  return lookRange.min + phase * lookRange.span
}

export function firstWanderDelay(phase: number): number {
  return wanderRange.min + phase * wanderRange.span
}
export const clockRate = 6
const fileTools = ['Read', 'Edit', 'Write', 'MultiEdit', 'NotebookEdit']
const recordingTools = ['Edit', 'Write', 'MultiEdit']
const waitingStates = ['질문 있음', '리뷰 대기']

export function seatPoint(room: Room, index: number, layout: OfficeLayout): Point | null {
  const seat = room.seats[index]
  return seat === undefined ? null : { x: Math.round((room.x + seat.x) * layout.tile), y: Math.round((room.y + seat.y) * layout.tile) }
}

function basename(path: string): string {
  return path.slice(path.lastIndexOf('/') + 1)
}

export function recordedDocument(session: SessionSummary): string | null {
  const last = session.lastTool
  if (session.state !== 'active' || last === null || last.target === null || !recordingTools.includes(last.tool)) {
    return null
  }
  return last.target.toLowerCase().endsWith('.md') ? basename(last.target) : null
}

export function toolLine(session: SessionSummary): string {
  if (session.state === 'ended') {
    return '퇴근했어요'
  }
  if (session.lastTool === null) {
    return '일을 시작했어요'
  }
  const document = recordedDocument(session)
  if (document !== null) {
    return `기록 중 · ${document}`
  }
  const { tool, target: rawTarget } = session.lastTool
  const target = rawTarget === null ? '' : ` · ${fileTools.includes(tool) ? basename(rawTarget) : rawTarget}`
  return `${tool}${target}`
}

const statusLines: Record<Exclude<OfficeStatus, 'working'>, string> = {
  director: '디렉터를 기다려요',
  stalled: '10분째 소식이 없어요',
  'your-turn': '내 차례 · 입력을 기다려요',
}

export function statusOf(session: SessionSummary, inbox: readonly InboxTask[], now: Date): OfficeStatus | null {
  if (session.state !== 'active') {
    return null
  }
  if (isWaitingForDirector(session, inbox)) {
    return 'director'
  }
  if (session.turn !== 'working') {
    return 'your-turn'
  }
  return now.getTime() - activityTime(session) > stalledAfterMillis ? 'stalled' : 'working'
}

function headlineOf(session: SessionSummary, status: OfficeStatus | null): string {
  return status === null || status === 'working' ? toolLine(session) : statusLines[status]
}

export function isAtWork(actor: Pick<Actor, 'status' | 'away'>): boolean {
  return actor.status === 'working' && !actor.away
}

export function taskLine(session: SessionSummary): string {
  if (session.taskId === null) {
    return '업무 연결 없음'
  }
  return session.taskTitle === null ? session.taskId : `${session.taskId} ${session.taskTitle}`
}

export function isWaitingForDirector(session: SessionSummary, inbox: readonly InboxTask[]): boolean {
  return (
    session.taskId !== null &&
    inbox.some((task) => task.projectId === session.projectId && task.id === session.taskId && waitingStates.includes(task.state))
  )
}

function isToday(iso: string | null, now: Date): boolean {
  if (iso === null) {
    return false
  }
  const date = new Date(iso)
  return date.getFullYear() === now.getFullYear() && date.getMonth() === now.getMonth() && date.getDate() === now.getDate()
}

const DEFAULT_CHARACTER: Character = 'cat'

function activityTime(session: SessionSummary): number {
  const times = [Date.parse(session.lastEventAt), session.lastTool === null ? Number.NaN : Date.parse(session.lastTool.at)].filter((time) => !Number.isNaN(time))
  return times.length === 0 ? 0 : Math.max(...times)
}

export function phaseOf(id: string): number {
  let hash = 2166136261
  for (let index = 0; index < id.length; index += 1) {
    hash = Math.imul(hash ^ id.charCodeAt(index), 16777619)
  }
  return (hash >>> 0) / 4294967296
}

export function placeSessions(
  sessions: readonly SessionSummary[],
  inbox: readonly InboxTask[],
  projectIds: readonly string[],
  layout: OfficeLayout,
  now: Date,
  roleCharacters: readonly RoleCharacter[] = [],
): Placement[] {
  const lounge = layout.rooms.find((room) => room.kind === 'lounge')
  const ordered = [...sessions].sort((left, right) => left.startedAt.localeCompare(right.startedAt) || left.id.localeCompare(right.id))
  const used = new Map<string, number>()
  const placements: Placement[] = []
  for (const session of ordered) {
    if (session.taskId === null) {
      continue
    }
    const working = session.state === 'active'
    if (!working && !isToday(session.endedAt, now)) {
      continue
    }
    const room = working ? roomForProject(layout, projectIds, session.projectId) : (lounge ?? null)
    if (room === null) {
      continue
    }
    const index = used.get(room.id) ?? 0
    const seat = seatPoint(room, index, layout)
    if (seat === null) {
      continue
    }
    used.set(room.id, index + 1)
    const status = statusOf(session, inbox, now)
    placements.push({
      id: session.id,
      projectId: session.projectId,
      role: session.role,
      character: characterOf(roleCharacters, session.projectId, session.role) ?? DEFAULT_CHARACTER,
      roomId: room.id,
      seat,
      working,
      status,
      attention: status === 'director',
      toolLine: headlineOf(session, status),
      taskLine: taskLine(session),
      lastActivityAt: activityTime(session),
      recording: status === 'working' && recordedDocument(session) !== null,
    })
  }
  return placements
}

interface Doorway {
  inside: Point
  gate: Point
}

function doorwayOf(room: Room, layout: OfficeLayout): Doorway | null {
  const door = room.doors.find((candidate) => candidate.wall === 'top' || candidate.wall === 'bottom')
  if (door === undefined) {
    return null
  }
  const x = Math.round((room.x + (door.from + door.to) / 2) * layout.tile)
  const bottom = door.wall === 'bottom'
  const edge = (bottom ? room.y + room.h : room.y) * layout.tile
  return {
    inside: { x, y: edge + (bottom ? -layout.tile / 2 : layout.tile / 2) },
    gate: { x, y: edge + (bottom ? layout.tile : -layout.tile) },
  }
}

function compact(points: Point[], start: Point): Point[] {
  const result: Point[] = []
  let last = start
  for (const point of points) {
    if (point.x !== last.x || point.y !== last.y) {
      result.push(point)
      last = point
    }
  }
  return result
}

export function planPath(from: Point, fromRoom: Room | null, toRoom: Room, seat: Point, layout: OfficeLayout): Point[] {
  const origin = fromRoom === null ? null : doorwayOf(fromRoom, layout)
  const target = doorwayOf(toRoom, layout)
  if (fromRoom !== null && fromRoom.id === toRoom.id) {
    return compact([{ x: seat.x, y: from.y }, seat], from)
  }
  if (target === null) {
    return compact([seat], from)
  }
  const points: Point[] = []
  if (origin !== null) {
    points.push({ x: from.x, y: origin.inside.y }, origin.inside, origin.gate)
  }
  points.push({ x: target.gate.x, y: origin?.gate.y ?? target.gate.y }, target.gate, target.inside, { x: seat.x, y: target.inside.y }, seat)
  return compact(points, from)
}

export function spawnPoint(room: Room, layout: OfficeLayout): Point {
  const doorway = doorwayOf(room, layout)
  return doorway === null ? { x: Math.round((room.x + room.w / 2) * layout.tile), y: Math.round((room.y + room.h / 2) * layout.tile) } : doorway.gate
}

export function facingOf(from: Point, to: Point, previous: Facing): Facing {
  if (to.x > from.x) {
    return 'right'
  }
  if (to.x < from.x) {
    return 'left'
  }
  if (to.y > from.y) {
    return 'down'
  }
  return to.y < from.y ? 'up' : previous
}

export function reconcileActors(
  current: readonly Actor[],
  placements: readonly Placement[],
  layout: OfficeLayout,
  instant: boolean,
  frozen: ReadonlySet<string> = new Set(),
): Actor[] {
  const roomById = new Map(layout.rooms.map((room) => [room.id, room]))
  const existing = new Map(current.map((actor) => [actor.id, actor]))
  const next: Actor[] = []
  for (const placement of placements) {
    const room = roomById.get(placement.roomId)
    if (room === undefined) {
      continue
    }
    const previous = existing.get(placement.id)
    const details = {
      role: placement.role,
      character: placement.character,
      working: placement.working,
      status: placement.status,
      attention: placement.attention,
      toolLine: placement.toolLine,
      taskLine: placement.taskLine,
      projectId: placement.projectId,
      seat: placement.seat,
      lastActivityAt: placement.lastActivityAt,
      recording: placement.recording,
    }
    if (previous === undefined) {
      const start = instant ? placement.seat : spawnPoint(room, layout)
      next.push({
        id: placement.id,
        ...details,
        roomId: placement.roomId,
        x: start.x,
        y: start.y,
        facing: 'down',
        path: instant ? [] : compact([{ x: start.x, y: start.y }, ...planPath(start, null, room, placement.seat, layout)], start),
        clock: 0,
        phase: phaseOf(placement.id),
        age: 0,
        breath: 0,
        gaze: null,
        lookIn: firstLookDelay(phaseOf(placement.id)),
        wanderIn: firstWanderDelay(phaseOf(placement.id)),
        away: false,
      })
      continue
    }
    if (frozen.has(previous.id)) {
      next.push({ ...previous, ...details, roomId: previous.roomId })
      continue
    }
    const moved = previous.roomId !== placement.roomId
    const atSeat = previous.x === placement.seat.x && previous.y === placement.seat.y
    const staysAway = previous.away && !instant && !moved
    if (!moved && (previous.path.length > 0 || atSeat || staysAway)) {
      next.push({ ...previous, ...details, ...(instant ? { breath: 0 as const, gaze: null } : {}) })
      continue
    }
    const fromRoom = roomById.get(previous.roomId) ?? null
    const start = { x: previous.x, y: previous.y }
    next.push({
      ...previous,
      ...details,
      roomId: placement.roomId,
      x: instant ? placement.seat.x : previous.x,
      y: instant ? placement.seat.y : previous.y,
      path: instant ? [] : planPath(start, fromRoom, room, placement.seat, layout),
      away: false,
      gaze: null,
      breath: instant ? 0 : previous.breath,
    })
  }
  return next
}

export function stepActor(actor: Actor, seconds: number): Actor {
  let remaining = walkSpeed * seconds
  let { x, y, facing } = actor
  const path = [...actor.path]
  while (remaining > 0 && path.length > 0) {
    const target = path[0] as Point
    const distance = Math.abs(target.x - x) + Math.abs(target.y - y)
    facing = facingOf({ x, y }, target, facing)
    if (distance <= remaining) {
      x = target.x
      y = target.y
      remaining -= distance
      path.shift()
    } else {
      x += Math.sign(target.x - x) * Math.min(Math.abs(target.x - x), remaining)
      y += Math.sign(target.y - y) * Math.min(Math.abs(target.y - y), remaining)
      remaining = 0
    }
  }
  return { ...actor, x, y, facing, path, clock: path.length > 0 ? actor.clock + seconds * clockRate : 0 }
}

export function isMoving(actor: Actor): boolean {
  return actor.path.length > 0
}
