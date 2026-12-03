import { useCallback, useEffect, useRef, useState } from 'react'
import type { Atlas } from './atlas'
import { officeLayout, type Room } from './layout'
import { renderOffice } from './render'
import { isMoving, reconcileActors, stepActor, type Actor, type Placement } from './scene'
import styles from './OfficePage.module.css'

const MAX_FRAME_SECONDS = 0.1
const BUBBLE_LIFT = 84

interface OfficeStageProps {
  assets: { atlas: Atlas; image: HTMLImageElement } | undefined
  placements: readonly Placement[]
  frozenProjects: ReadonlySet<string>
  reducedMotion: boolean
  ready: boolean
  roomTitle: (room: Room) => string
}

function frozenIds(actors: readonly Actor[], frozenProjects: ReadonlySet<string>): Set<string> {
  return new Set(actors.filter((actor) => frozenProjects.has(actor.projectId)).map((actor) => actor.id))
}

export function OfficeStage({ assets, placements, frozenProjects, reducedMotion, ready, roomTitle }: OfficeStageProps) {
  const canvasRef = useRef<HTMLCanvasElement>(null)
  const bubbleRefs = useRef(new Map<string, HTMLDivElement>())
  const actorsRef = useRef<Actor[]>([])
  const frameRef = useRef<number | null>(null)
  const lastTimeRef = useRef(0)
  const frozenRef = useRef(frozenProjects)
  const seededRef = useRef(false)
  const [actorViews, setActorViews] = useState<Actor[]>([])
  const width = officeLayout.cols * officeLayout.tile
  const height = officeLayout.rows * officeLayout.tile

  frozenRef.current = frozenProjects

  const draw = useCallback(() => {
    const context = canvasRef.current?.getContext('2d')
    if (assets === undefined || context === null || context === undefined) {
      return
    }
    renderOffice(context, assets.image, assets.atlas, officeLayout, actorsRef.current)
    for (const actor of actorsRef.current) {
      const bubble = bubbleRefs.current.get(actor.id)
      if (bubble !== undefined) {
        bubble.style.left = `${(actor.x / width) * 100}%`
        bubble.style.top = `${((actor.y - BUBBLE_LIFT) / height) * 100}%`
      }
    }
  }, [assets, width, height])

  const tick = useCallback(
    (time: number) => {
      const seconds = Math.min(MAX_FRAME_SECONDS, (time - lastTimeRef.current) / 1000)
      lastTimeRef.current = time
      const frozen = frozenIds(actorsRef.current, frozenRef.current)
      actorsRef.current = actorsRef.current.map((actor) => (frozen.has(actor.id) ? actor : stepActor(actor, seconds)))
      draw()
      const animating = actorsRef.current.some((actor) => isMoving(actor) && !frozen.has(actor.id))
      frameRef.current = animating ? requestAnimationFrame(tick) : null
    },
    [draw],
  )

  const start = useCallback(() => {
    if (frameRef.current === null) {
      lastTimeRef.current = performance.now()
      frameRef.current = requestAnimationFrame(tick)
    }
  }, [tick])

  useEffect(() => {
    if (!ready) {
      return
    }
    const instant = reducedMotion || !seededRef.current
    seededRef.current = true
    const frozen = frozenIds(actorsRef.current, frozenProjects)
    actorsRef.current = reconcileActors(actorsRef.current, placements, officeLayout, instant, frozen)
    setActorViews(actorsRef.current)
    draw()
    start()
  }, [placements, frozenProjects, reducedMotion, ready, draw, start])

  useEffect(() => {
    draw()
    start()
  }, [actorViews, draw, start])

  useEffect(
    () => () => {
      if (frameRef.current !== null) {
        cancelAnimationFrame(frameRef.current)
        frameRef.current = null
      }
    },
    [],
  )

  return (
    <div className={styles.stage} aria-busy={assets === undefined}>
      <canvas ref={canvasRef} className={styles.canvas} width={width} height={height} aria-label="라이브 오피스 그림. 방 네 개: 업무 공간 둘, 회의실, 휴게실" role="img" />
      {officeLayout.rooms.map((room) => (
        <span
          key={room.id}
          className={styles.roomLabel}
          style={{ left: `${((room.x * officeLayout.tile) / width) * 100}%`, top: `${((room.y * officeLayout.tile) / height) * 100}%` }}
        >
          {String(officeLayout.rooms.indexOf(room) + 1).padStart(2, '0')} {roomTitle(room)}
        </span>
      ))}
      <ul className={styles.bubbles} aria-label="개미 상태">
        {actorViews.map((actor) => (
          <li
            key={actor.id}
            ref={(element) => {
              if (element === null) {
                bubbleRefs.current.delete(actor.id)
              } else {
                bubbleRefs.current.set(actor.id, element as unknown as HTMLDivElement)
                element.style.left = `${(actor.x / width) * 100}%`
                element.style.top = `${((actor.y - BUBBLE_LIFT) / height) * 100}%`
              }
            }}
            className={styles.bubble}
            data-attention={actor.attention}
            data-working={actor.working}
          >
            {actor.attention ? (
              <span className={styles.attention} role="img" aria-label="디렉터를 기다려요">
                !
              </span>
            ) : null}
            <span className={styles.bubbleTool}>{actor.toolLine}</span>
            <span className={styles.bubbleTask}>
              {actor.role === null ? '미배정' : `${actor.role} 개미`} · {actor.taskLine}
            </span>
          </li>
        ))}
      </ul>
    </div>
  )
}
