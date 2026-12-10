import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import type { Atlas } from './atlas'
import { officeLayout, type Room } from './layout'
import { renderOffice } from './render'
import { advanceActors } from './ambient'
import { stackBubbles } from './bubbles'
import { isMoving, reconcileActors, type Actor, type OfficeStatus, type Placement } from './scene'
import styles from './OfficePage.module.css'

const MAX_FRAME_SECONDS = 0.25
const IDLE_FRAME_MS = 125
const BUBBLE_LIFT = 84

interface OfficeStageProps {
  assets: { atlas: Atlas; image: HTMLImageElement } | undefined
  placements: readonly Placement[]
  frozenProjects: ReadonlySet<string>
  reducedMotion: boolean
  ready: boolean
  roomTitle: (room: Room) => string
  random?: () => number
  clock?: () => number
}

function DocumentIcon() {
  return (
    <svg className={styles.recordIcon} viewBox="0 0 16 16" width="12" height="12" role="img" aria-label="문서에 기록 중" focusable="false">
      <path d="M3.5 1.5h6l3 3v10h-9z" fill="none" stroke="currentColor" strokeWidth="1.3" strokeLinejoin="round" />
      <path d="M9.5 1.5v3h3M5.5 8h5M5.5 10.5h5" fill="none" stroke="currentColor" strokeWidth="1.3" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  )
}

function frozenIds(actors: readonly Actor[], frozenProjects: ReadonlySet<string>): Set<string> {
  return new Set(actors.filter((actor) => frozenProjects.has(actor.projectId)).map((actor) => actor.id))
}

const statusNames: Record<OfficeStatus, string> = {
  working: '일하는 중',
  'your-turn': '내 차례',
  director: '디렉터 기다림',
  stalled: '오래 멈춤',
}

export function OfficeStage({ assets, placements, frozenProjects, reducedMotion, ready, roomTitle, random = Math.random, clock = () => Date.now() }: OfficeStageProps) {
  const canvasRef = useRef<HTMLCanvasElement>(null)
  const bubbleRefs = useRef(new Map<string, HTMLDivElement>())
  const bubbleSizes = useRef(new Map<string, { width: number; height: number }>())
  const actorsRef = useRef<Actor[]>([])
  const frameRef = useRef<number | null>(null)
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null)
  const reducedRef = useRef(reducedMotion)
  const randomRef = useRef(random)
  const clockRef = useRef(clock)
  const lastTimeRef = useRef(0)
  const frozenRef = useRef(frozenProjects)
  const seededRef = useRef(false)
  const [actorViews, setActorViews] = useState<Actor[]>([])
  const width = officeLayout.cols * officeLayout.tile
  const height = officeLayout.rows * officeLayout.tile

  frozenRef.current = frozenProjects
  reducedRef.current = reducedMotion
  randomRef.current = random
  clockRef.current = clock

  const draw = useCallback(() => {
    const context = canvasRef.current?.getContext('2d')
    if (assets === undefined || context === null || context === undefined) {
      return
    }
    renderOffice(context, assets.image, assets.atlas, officeLayout, actorsRef.current)
    const canvas = canvasRef.current
    const scale = canvas === null || canvas.clientWidth === 0 ? 1 : canvas.clientWidth / width
    const boxes = actorsRef.current.flatMap((actor) => {
      const size = bubbleSizes.current.get(actor.id)
      return size === undefined ? [] : [{ id: actor.id, x: actor.x * scale, y: (actor.y - BUBBLE_LIFT) * scale, ...size }]
    })
    const lifts = stackBubbles(boxes)
    for (const actor of actorsRef.current) {
      const bubble = bubbleRefs.current.get(actor.id)
      if (bubble !== undefined) {
        bubble.style.left = `${(actor.x / width) * 100}%`
        bubble.style.top = `calc(${((actor.y - BUBBLE_LIFT) / height) * 100}% - ${lifts.get(actor.id) ?? 0}px)`
      }
    }
  }, [assets, width, height])

  const stop = useCallback(() => {
    if (frameRef.current !== null) {
      cancelAnimationFrame(frameRef.current)
      frameRef.current = null
    }
    if (timerRef.current !== null) {
      clearTimeout(timerRef.current)
      timerRef.current = null
    }
  }, [])

  const tick = useCallback(
    (time: number) => {
      frameRef.current = null
      const seconds = Math.min(MAX_FRAME_SECONDS, (time - lastTimeRef.current) / 1000)
      lastTimeRef.current = time
      const frozen = frozenIds(actorsRef.current, frozenRef.current)
      const ambient = !reducedRef.current
      actorsRef.current = advanceActors(actorsRef.current, seconds, { layout: officeLayout, random: randomRef.current, now: clockRef.current(), ambient, frozen })
      draw()
      if (document.hidden) {
        return
      }
      const animating = actorsRef.current.some((actor) => isMoving(actor) && !frozen.has(actor.id))
      if (animating) {
        frameRef.current = requestAnimationFrame(tick)
      } else if (ambient && actorsRef.current.some((actor) => !frozen.has(actor.id))) {
        timerRef.current = setTimeout(() => {
          timerRef.current = null
          tick(performance.now())
        }, IDLE_FRAME_MS)
      }
    },
    [draw],
  )

  const start = useCallback(() => {
    stop()
    if (!document.hidden) {
      lastTimeRef.current = performance.now()
      frameRef.current = requestAnimationFrame(tick)
    }
  }, [tick, stop])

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

  useLayoutEffect(() => {
    bubbleSizes.current.clear()
    for (const [id, bubble] of bubbleRefs.current) {
      bubbleSizes.current.set(id, { width: bubble.offsetWidth, height: bubble.offsetHeight })
    }
  }, [actorViews])

  useEffect(() => {
    draw()
    start()
  }, [actorViews, draw, start])

  useEffect(() => {
    const onVisibility = () => {
      if (document.hidden) {
        stop()
      } else {
        start()
      }
    }
    document.addEventListener('visibilitychange', onVisibility)
    return () => {
      document.removeEventListener('visibilitychange', onVisibility)
      stop()
    }
  }, [start, stop])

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
            data-status={actor.status ?? 'off'}
          >
            {actor.attention ? (
              <span className={styles.attention} role="img" aria-label="디렉터를 기다려요">
                !
              </span>
            ) : null}
            <span className={styles.bubbleTool}>
              {actor.status === null ? null : <span className={styles.statusDot} data-status={actor.status} role="img" aria-label={statusNames[actor.status]} />}
              {actor.recording ? <DocumentIcon /> : null}
              {actor.toolLine}
            </span>
            <span className={styles.bubbleTask}>
              {actor.role === null ? '미배정' : `${actor.role} 개미`} · {actor.taskLine}
            </span>
          </li>
        ))}
      </ul>
    </div>
  )
}
