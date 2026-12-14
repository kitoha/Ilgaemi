import { readFileSync } from 'node:fs'
import { join } from 'node:path'

interface Frame {
  group: string
  x: number
  y: number
  w: number
  h: number
  anchor?: { x: number; y: number }
}

interface Atlas {
  image: string
  size: { w: number; h: number }
  tile: number
  characterHeight: number
  frames: Record<string, Frame>
}

const directory = join(process.cwd(), 'public', 'office')
const atlas = JSON.parse(readFileSync(join(directory, 'office-atlas.json'), 'utf8')) as Atlas
const names = Object.keys(atlas.frames)

function pngSize(file: string): { w: number; h: number } {
  const bytes = readFileSync(file)
  return { w: bytes.readUInt32BE(16), h: bytes.readUInt32BE(20) }
}

describe('라이브 오피스 에셋', () => {
  it('시트 그림 크기가 atlas에 적힌 크기와 같다', () => {
    expect(pngSize(join(directory, atlas.image))).toEqual(atlas.size)
  })

  it('모든 칸이 시트 안에 있고 서로 겹치지 않는다', () => {
    for (const name of names) {
      const frame = atlas.frames[name] as Frame
      expect(frame.x, name).toBeGreaterThanOrEqual(0)
      expect(frame.y, name).toBeGreaterThanOrEqual(0)
      expect(frame.x + frame.w, name).toBeLessThanOrEqual(atlas.size.w)
      expect(frame.y + frame.h, name).toBeLessThanOrEqual(atlas.size.h)
    }
    for (const [index, first] of names.entries()) {
      for (const second of names.slice(index + 1)) {
        const a = atlas.frames[first] as Frame
        const b = atlas.frames[second] as Frame
        const overlaps = a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h
        expect(overlaps, `${first} / ${second}`).toBe(false)
      }
    }
  })

  it('바닥 5종은 48px 정사각형이다', () => {
    const floors = names.filter((name) => atlas.frames[name]?.group === 'floors')
    expect(floors.sort()).toEqual(['floor_checker_bw', 'floor_wood_sage', 'floor_wood_slate', 'floor_wood_terracotta', 'floor_wood_walnut'])
    for (const name of floors) {
      expect(atlas.frames[name]).toMatchObject({ w: atlas.tile, h: atlas.tile })
    }
  })

  it('벽 모서리 네 방향이 있고 서로 같은 크기다', () => {
    const corners = ['wall_corner_tl', 'wall_corner_tr', 'wall_corner_bl', 'wall_corner_br'].map((name) => atlas.frames[name])
    expect(corners.every((corner) => corner !== undefined)).toBe(true)
    const [first, ...rest] = corners as Frame[]
    for (const corner of rest) {
      expect([corner.w, corner.h]).toEqual([(first as Frame).w, (first as Frame).h])
    }
  })

  it('캐릭터는 고양이·시바·펭귄만 있고 개미는 없다', () => {
    const characters = names.filter((name) => atlas.frames[name]?.group === 'characters')
    expect(characters.some((name) => name.startsWith('ant'))).toBe(false)
    for (const role of ['cat', 'shiba', 'penguin']) {
      for (const pose of ['idle', 'work']) {
        expect(names, `${role}_${pose}`).toContain(`${role}_${pose}`)
      }
      for (const direction of ['down', 'up', 'left', 'right']) {
        for (const frame of ['idle', 'walk_1', 'walk_2']) {
          expect(names, `${role}_${direction}_${frame}`).toContain(`${role}_${direction}_${frame}`)
        }
      }
    }
  })

  it('캐릭터 칸은 발 밑 가운데를 기준점으로 갖고 키가 약 70px이다', () => {
    for (const name of names.filter((candidate) => atlas.frames[candidate]?.group === 'characters')) {
      const frame = atlas.frames[name] as Frame
      expect(frame.anchor, name).toEqual({ x: Math.floor(frame.w / 2), y: frame.h })
      expect(frame.h, name).toBeGreaterThanOrEqual(atlas.characterHeight)
      expect(frame.h, name).toBeLessThanOrEqual(atlas.characterHeight * 1.3)
    }
  })
})
