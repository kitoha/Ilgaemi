import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import type { Atlas } from './atlas'
import { officeLayout, roomForProject, workspaceRooms } from './layout'
import { renderOffice, type DrawTarget } from './render'
import type { Actor } from './scene'

const atlas = JSON.parse(readFileSync(join(process.cwd(), 'public', 'office', 'office-atlas.json'), 'utf8')) as Atlas

function recordingTarget() {
  const draws: { sx: number; sy: number; dx: number; dy: number; w: number; alpha: number }[] = []
  const target: DrawTarget = {
    drawImage: ((_image: unknown, sx: number, sy: number, w: number, _h: number, dx: number, dy: number) => {
      draws.push({ sx, sy, dx, dy, w, alpha: target.globalAlpha })
    }) as DrawTarget['drawImage'],
    fillRect: vi.fn(),
    save: vi.fn(),
    restore: vi.fn(),
    translate: vi.fn(),
    scale: vi.fn(),
    fillStyle: '',
    imageSmoothingEnabled: true,
    globalAlpha: 1,
  }
  return { target, draws }
}

describe('오피스 배치 데이터', () => {
  it('방이 네 개이고 업무 공간 둘, 회의실, 휴게실이다', () => {
    expect(officeLayout.rooms.map((room) => room.kind)).toEqual(['workspace', 'workspace', 'meeting', 'lounge'])
  })

  it('가구와 바닥은 모두 에셋 목록에 있는 이름이다', () => {
    for (const room of officeLayout.rooms) {
      expect(atlas.frames[room.floor], room.id).toBeDefined()
      for (const patch of room.patches ?? []) {
        expect(atlas.frames[patch.tile], patch.tile).toBeDefined()
      }
      for (const item of room.furniture) {
        expect(atlas.frames[item.sprite], `${room.id} ${item.sprite}`).toBeDefined()
      }
    }
  })

  it('가구는 방 바닥 안에 놓이고 방끼리 겹치지 않는다', () => {
    const tile = officeLayout.tile
    for (const room of officeLayout.rooms) {
      for (const item of room.furniture) {
        const frame = atlas.frames[item.sprite]
        expect(frame).toBeDefined()
        const right = item.x * tile + (frame?.w ?? 0)
        const bottom = item.y * tile + (frame?.h ?? 0)
        expect(item.x, `${room.id} ${item.sprite}`).toBeGreaterThanOrEqual(0)
        expect(item.y, `${room.id} ${item.sprite}`).toBeGreaterThanOrEqual(0)
        expect(right, `${room.id} ${item.sprite}`).toBeLessThanOrEqual(room.w * tile)
        expect(bottom, `${room.id} ${item.sprite}`).toBeLessThanOrEqual(room.h * tile)
      }
    }
    for (const [index, first] of officeLayout.rooms.entries()) {
      for (const second of officeLayout.rooms.slice(index + 1)) {
        const apart = first.x + first.w < second.x || second.x + second.w < first.x || first.y + first.h < second.y || second.y + second.h < first.y
        expect(apart, `${first.id} / ${second.id}`).toBe(true)
      }
      expect((first.x + first.w + 1) * officeLayout.tile).toBeLessThanOrEqual(officeLayout.cols * officeLayout.tile)
      expect((first.y + first.h + 1) * officeLayout.tile).toBeLessThanOrEqual(officeLayout.rows * officeLayout.tile)
    }
  })

  it('어슬렁 지점은 방 안 같은 줄에 있고 가구 발판과 겹치지 않으며 그 줄을 걸어도 가구에 걸리지 않는다', () => {
    const tile = officeLayout.tile
    for (const room of officeLayout.rooms) {
      const spots = room.wander ?? []
      if (room.kind !== 'meeting') {
        expect(spots.length, room.id).toBeGreaterThanOrEqual(3)
      }
      expect(new Set(spots.map((spot) => spot.y)).size, room.id).toBeLessThanOrEqual(1)
      const footprints = room.furniture.map((item) => {
        const frame = atlas.frames[item.sprite]
        return { sprite: item.sprite, left: item.x * tile, right: item.x * tile + (frame?.w ?? 0), top: item.y * tile, bottom: item.y * tile + (frame?.h ?? 0) }
      })
      for (const spot of spots) {
        expect(spot.x * tile, room.id).toBeGreaterThan(0)
        expect(spot.x * tile, room.id).toBeLessThan(room.w * tile)
        expect(spot.y * tile, room.id).toBeLessThan(room.h * tile)
        for (const seat of room.seats) {
          expect(Math.hypot((spot.x - seat.x) * tile, (spot.y - seat.y) * tile), `${room.id} 자리`).toBeGreaterThan(tile * 0.8)
        }
      }
      if (spots.length > 0) {
        const lane = (spots[0]?.y ?? 0) * tile
        const from = Math.min(...spots.map((spot) => spot.x)) * tile
        const to = Math.max(...spots.map((spot) => spot.x)) * tile
        for (const item of footprints) {
          const crossesLane = lane > item.top && lane < item.bottom && to > item.left && from < item.right
          expect(crossesLane, `${room.id} ${item.sprite}`).toBe(false)
        }
      }
    }
  })

  it('프로젝트는 순서대로 업무 공간 방 하나씩 차지한다', () => {
    const [first, second] = workspaceRooms(officeLayout)
    expect(roomForProject(officeLayout, ['a', 'b'], 'a')).toBe(first)
    expect(roomForProject(officeLayout, ['a', 'b'], 'b')).toBe(second)
    expect(roomForProject(officeLayout, ['a', 'b', 'c'], 'c')).toBeNull()
    expect(roomForProject(officeLayout, ['a'], 'zzz')).toBeNull()
  })
})

describe('오피스 그리기', () => {
  it('바닥 타일을 방 크기만큼 깔고 어두운 바탕을 먼저 칠한다', () => {
    const { target, draws } = recordingTarget()
    renderOffice(target, {} as CanvasImageSource, atlas, officeLayout)

    expect(target.imageSmoothingEnabled).toBe(false)
    expect(target.fillRect).toHaveBeenCalledWith(0, 0, 23 * 48, 18 * 48)
    const terracotta = atlas.frames.floor_wood_terracotta
    const floorDraws = draws.filter((draw) => draw.sx === terracotta?.x && draw.sy === terracotta?.y)
    expect(floorDraws).toHaveLength(10 * 7)
  })

  it('문 자리에는 벽을 그리지 않는다', () => {
    const { target, draws } = recordingTarget()
    renderOffice(target, {} as CanvasImageSource, atlas, officeLayout)

    const horizontal = atlas.frames.wall_horizontal
    const topWallY = 10 * 48 - (horizontal?.h ?? 0)
    const meetingTopWalls = draws.filter((draw) => draw.sx === horizontal?.x && draw.sy === horizontal?.y && draw.dy === topWallY && draw.dx >= 48 && draw.dx < 48 + 10 * 48)
    expect(meetingTopWalls.length).toBe(10 - 2)
  })

  it('서 있는 캐릭터는 숨쉬는 동안 1픽셀 올라가고 걷는 중에는 올라가지 않는다', () => {
    const base = { id: 'a', projectId: 'p', role: null, character: 'cat', roomId: 'lounge', x: 600, y: 600, facing: 'down', path: [], working: false, attention: false, toolLine: '', taskLine: '', clock: 0, gaze: null, away: false } as unknown as Actor
    function topOf(actor: Actor): number {
      const { target, draws } = recordingTarget()
      renderOffice(target, {} as CanvasImageSource, atlas, { ...officeLayout, rooms: [] }, [actor])
      return draws.at(-1)?.dy ?? 0
    }
    expect(topOf({ ...base, breath: 0 }) - topOf({ ...base, breath: 1 })).toBe(1)
    const walking = { ...base, path: [{ x: 700, y: 600 }] }
    expect(topOf({ ...walking, breath: 1 })).toBe(topOf({ ...walking, breath: 0 }))
  })

  it('일하는 중인 캐릭터만 작업 그림이고 오래 멈춘 캐릭터는 흐리게 그린다', () => {
    const base = { id: 'a', projectId: 'p', role: null, character: 'cat', roomId: 'lounge', x: 600, y: 600, facing: 'down', path: [], working: true, attention: false, toolLine: '', taskLine: '', clock: 0, gaze: null, away: false, breath: 0 } as unknown as Actor
    function lastDraw(actor: Actor) {
      const { target, draws } = recordingTarget()
      renderOffice(target, {} as CanvasImageSource, atlas, { ...officeLayout, rooms: [] }, [actor])
      return { draw: draws.at(-1), alpha: target.globalAlpha }
    }
    const work = atlas.frames.cat_work
    const idle = atlas.frames.cat_idle

    expect(lastDraw({ ...base, status: 'working' }).draw?.sx).toBe(work?.x)
    expect(lastDraw({ ...base, status: 'your-turn' }).draw?.sx).toBe(idle?.x)
    const stalled = lastDraw({ ...base, status: 'stalled' })
    expect(stalled.draw?.sx).toBe(idle?.x)
    expect(stalled.draw?.alpha).toBe(0.5)
    expect(stalled.alpha).toBe(1)
    expect(lastDraw({ ...base, status: 'working' }).draw?.alpha).toBe(1)
  })

  it('없는 에셋 이름이 있으면 어떤 이름인지 알려 준다', () => {
    const { target } = recordingTarget()
    const broken = { ...officeLayout, rooms: [{ ...officeLayout.rooms[0]!, floor: 'nope' }] }
    expect(() => renderOffice(target, {} as CanvasImageSource, atlas, broken)).toThrow('nope')
  })
})
