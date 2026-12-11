import type { Atlas, AtlasFrame } from './atlas'
import { spriteFor } from './characters'
import type { OfficeLayout, Room, WallSide } from './layout'
import { isAtWork, isMoving, type Actor } from './scene'

export type DrawTarget = Pick<CanvasRenderingContext2D, 'drawImage' | 'fillRect' | 'save' | 'restore' | 'translate' | 'scale'> & {
  fillStyle: CanvasRenderingContext2D['fillStyle']
  imageSmoothingEnabled: boolean
  globalAlpha: number
}

const stalledAlpha = 0.5

export const officeBackground = '#12141a'

function frameOf(atlas: Atlas, name: string): AtlasFrame {
  const frame = atlas.frames[name]
  if (frame === undefined) {
    throw new Error(`오피스 에셋에 ${name}이 없어요`)
  }
  return frame
}

function blit(target: DrawTarget, image: CanvasImageSource, frame: AtlasFrame, x: number, y: number, width = frame.w, height = frame.h) {
  target.drawImage(image, frame.x, frame.y, width, height, x, y, width, height)
}

function blitFlipped(target: DrawTarget, image: CanvasImageSource, frame: AtlasFrame, x: number, y: number) {
  target.save()
  target.translate(x, y + frame.h)
  target.scale(1, -1)
  target.drawImage(image, frame.x, frame.y, frame.w, frame.h, 0, 0, frame.w, frame.h)
  target.restore()
}

function insideDoor(room: Room, wall: WallSide, offset: number, length: number, tile: number): boolean {
  return room.doors.some((door) => door.wall === wall && offset + length > door.from * tile && offset < door.to * tile)
}

function drawFloor(target: DrawTarget, image: CanvasImageSource, atlas: Atlas, room: Room, tile: number) {
  const floor = frameOf(atlas, room.floor)
  for (let column = 0; column < room.w; column += 1) {
    for (let row = 0; row < room.h; row += 1) {
      blit(target, image, floor, (room.x + column) * tile, (room.y + row) * tile)
    }
  }
  for (const patch of room.patches ?? []) {
    const frame = frameOf(atlas, patch.tile)
    for (let column = 0; column < patch.w; column += 1) {
      for (let row = 0; row < patch.h; row += 1) {
        blit(target, image, frame, (room.x + patch.x + column) * tile, (room.y + patch.y + row) * tile)
      }
    }
  }
}

function drawWalls(target: DrawTarget, image: CanvasImageSource, atlas: Atlas, room: Room, tile: number) {
  const horizontal = frameOf(atlas, 'wall_horizontal')
  const vertical = frameOf(atlas, 'wall_vertical')
  const left = room.x * tile
  const top = room.y * tile
  const width = room.w * tile
  const height = room.h * tile

  for (let offset = 0; offset < width; offset += horizontal.w) {
    const length = Math.min(horizontal.w, width - offset)
    if (!insideDoor(room, 'top', offset, length, tile)) {
      blit(target, image, horizontal, left + offset, top - horizontal.h, length)
    }
    if (!insideDoor(room, 'bottom', offset, length, tile)) {
      blitFlipped(target, image, horizontal, left + offset, top + height)
    }
  }
  for (let offset = 0; offset < height; offset += vertical.h) {
    const length = Math.min(vertical.h, height - offset)
    if (!insideDoor(room, 'left', offset, length, tile)) {
      blit(target, image, vertical, left - vertical.w, top + offset, vertical.w, length)
    }
    if (!insideDoor(room, 'right', offset, length, tile)) {
      blit(target, image, vertical, left + width, top + offset, vertical.w, length)
    }
  }

  const topLeft = frameOf(atlas, 'wall_corner_tl')
  const topRight = frameOf(atlas, 'wall_corner_tr')
  const bottomLeft = frameOf(atlas, 'wall_corner_bl')
  const bottomRight = frameOf(atlas, 'wall_corner_br')
  blit(target, image, topLeft, left - vertical.w, top - horizontal.h)
  blit(target, image, topRight, left + width + vertical.w - topRight.w, top - horizontal.h)
  blit(target, image, bottomLeft, left - vertical.w, top + height + horizontal.h - bottomLeft.h)
  blit(target, image, bottomRight, left + width + vertical.w - bottomRight.w, top + height + horizontal.h - bottomRight.h)
}

function drawFurniture(target: DrawTarget, image: CanvasImageSource, atlas: Atlas, room: Room, tile: number) {
  const items = room.furniture
    .map((item) => ({ item, frame: frameOf(atlas, item.sprite) }))
    .sort((a, b) => a.item.y * tile + a.frame.h - (b.item.y * tile + b.frame.h))
  for (const { item, frame } of items) {
    blit(target, image, frame, Math.round((room.x + item.x) * tile), Math.round((room.y + item.y) * tile))
  }
}

function drawActors(target: DrawTarget, image: CanvasImageSource, atlas: Atlas, actors: readonly Actor[]) {
  for (const actor of [...actors].sort((a, b) => a.y - b.y)) {
    const moving = isMoving(actor)
    const sprite = spriteFor({
      character: actor.character,
      facing: actor.facing,
      moving,
      working: isAtWork(actor),
      clock: actor.clock,
      gaze: actor.gaze,
    })
    const frame = frameOf(atlas, sprite.name)
    const left = Math.round(actor.x - (frame.anchor?.x ?? frame.w / 2))
    const top = Math.round(actor.y - frame.h - sprite.bounce - (moving ? 0 : actor.breath))
    target.globalAlpha = actor.status === 'stalled' ? stalledAlpha : 1
    if (sprite.flip) {
      target.save()
      target.translate(left + frame.w, top)
      target.scale(-1, 1)
      target.drawImage(image, frame.x, frame.y, frame.w, frame.h, 0, 0, frame.w, frame.h)
      target.restore()
    } else {
      blit(target, image, frame, left, top)
    }
  }
  target.globalAlpha = 1
}

export function renderOffice(target: DrawTarget, image: CanvasImageSource, atlas: Atlas, layout: OfficeLayout, actors: readonly Actor[] = []) {
  target.imageSmoothingEnabled = false
  target.fillStyle = officeBackground
  target.fillRect(0, 0, layout.cols * layout.tile, layout.rows * layout.tile)
  for (const room of layout.rooms) {
    drawFloor(target, image, atlas, room, layout.tile)
  }
  for (const room of layout.rooms) {
    drawWalls(target, image, atlas, room, layout.tile)
  }
  for (const room of layout.rooms) {
    drawFurniture(target, image, atlas, room, layout.tile)
  }
  drawActors(target, image, atlas, actors)
}
