import type { Facing } from './characters'
import type { OfficeLayout, Room } from './layout'
import { idleSeconds, lookRange, planPath, stepActor, wanderRange, isMoving, type Actor, type Point } from './scene'

export interface AmbientEnv {
  layout: OfficeLayout
  random: () => number
  now: number
  ambient: boolean
  frozen: ReadonlySet<string>
}

const breathPeriodSeconds = 3.6
const sideGazes: readonly Facing[] = ['left', 'right']
const allGazes: readonly Facing[] = ['up', 'down', 'left', 'right']

export function breathOf(age: number, phase: number): 0 | 1 {
  return Math.sin((age / breathPeriodSeconds + phase) * Math.PI * 2) > 0 ? 1 : 0
}

function pick<T>(items: readonly T[], random: () => number): T {
  return items[Math.min(items.length - 1, Math.floor(random() * items.length))] as T
}

function spotsOf(room: Room, layout: OfficeLayout): Point[] {
  return (room.wander ?? []).map((spot) => ({ x: Math.round((room.x + spot.x) * layout.tile), y: Math.round((room.y + spot.y) * layout.tile) }))
}

function destinationOf(actor: Actor): Point {
  return actor.path.at(-1) ?? { x: actor.x, y: actor.y }
}

function near(left: Point, right: Point, distance: number): boolean {
  return Math.abs(left.x - right.x) < distance && Math.abs(left.y - right.y) < distance
}

function routeTo(actor: Actor, spot: Point): Point[] {
  const corner = { x: actor.x, y: spot.y }
  const path = corner.x === actor.x && corner.y === actor.y ? [spot] : [corner, spot]
  return path.filter((point) => point.x !== actor.x || point.y !== actor.y)
}

function wander(actor: Actor, others: readonly Actor[], room: Room, env: AmbientEnv): Actor {
  const spots = spotsOf(room, env.layout)
  const candidates: { point: Point; seat: boolean }[] = spots.map((point) => ({ point, seat: false }))
  if (actor.away && !actor.working) {
    candidates.push({ point: actor.seat, seat: true })
  }
  const free = candidates.filter(
    ({ point }) =>
      !near(point, { x: actor.x, y: actor.y }, env.layout.tile / 2) &&
      !others.some((other) => other.id !== actor.id && (near(point, { x: other.x, y: other.y }, env.layout.tile * 0.8) || near(point, destinationOf(other), env.layout.tile * 0.8))),
  )
  if (free.length === 0) {
    return actor
  }
  const chosen = pick(free, env.random)
  const path = chosen.seat ? planPath({ x: actor.x, y: actor.y }, room, room, actor.seat, env.layout) : routeTo(actor, chosen.point)
  return { ...actor, path, gaze: null, away: !chosen.seat }
}

function ambientStep(actor: Actor, seconds: number, others: readonly Actor[], env: AmbientEnv): Actor {
  const room = env.layout.rooms.find((candidate) => candidate.id === actor.roomId)
  const age = actor.age + seconds
  let next: Actor = { ...actor, age, breath: breathOf(age, actor.phase), lookIn: actor.lookIn - seconds, wanderIn: actor.wanderIn - seconds }
  if (room === undefined) {
    return next
  }
  const recentlyActive = env.now - actor.lastActivityAt < idleSeconds * 1000
  if (actor.working && actor.away && recentlyActive) {
    const home = planPath({ x: actor.x, y: actor.y }, room, room, actor.seat, env.layout)
    return { ...next, away: false, gaze: null, path: home, wanderIn: wanderRange.min + env.random() * wanderRange.span }
  }
  const restless = actor.working && !actor.away && !recentlyActive
  const roaming = !actor.working || actor.away
  if (restless || (roaming && next.wanderIn <= 0)) {
    const moved = wander(next, others, room, env)
    return { ...moved, wanderIn: wanderRange.min + env.random() * wanderRange.span }
  }
  if (next.lookIn <= 0) {
    const standing = !actor.working || actor.away
    const gazes = actor.character === 'penguin' ? (standing ? allGazes : []) : sideGazes
    next = { ...next, lookIn: lookRange.min + env.random() * lookRange.span, gaze: gazes.length === 0 ? null : pick(gazes, env.random) }
  }
  return next
}

export function advanceActors(actors: readonly Actor[], seconds: number, env: AmbientEnv): Actor[] {
  const result: Actor[] = []
  for (const actor of actors) {
    if (env.frozen.has(actor.id)) {
      result.push(actor)
      continue
    }
    const stepped = stepActor(actor, seconds)
    result.push(!env.ambient || isMoving(stepped) ? stepped : ambientStep(stepped, seconds, result.concat(actors.slice(result.length + 1)), env))
  }
  return result
}
