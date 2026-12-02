import layoutData from './layout.json'

export type RoomKind = 'workspace' | 'meeting' | 'lounge'
export type WallSide = 'top' | 'bottom' | 'left' | 'right'

export interface Door {
  wall: WallSide
  from: number
  to: number
}

export interface Furniture {
  sprite: string
  x: number
  y: number
}

export interface FloorPatch {
  tile: string
  x: number
  y: number
  w: number
  h: number
}

export interface Seat {
  x: number
  y: number
}

export interface Room {
  id: string
  kind: RoomKind
  label: string
  x: number
  y: number
  w: number
  h: number
  floor: string
  patches?: FloorPatch[]
  doors: Door[]
  seats: Seat[]
  wander?: Seat[]
  furniture: Furniture[]
}

export interface OfficeLayout {
  tile: number
  cols: number
  rows: number
  rooms: Room[]
}

export const officeLayout = layoutData as OfficeLayout

export function workspaceRooms(layout: OfficeLayout): Room[] {
  return layout.rooms.filter((room) => room.kind === 'workspace')
}

export function roomForProject(layout: OfficeLayout, projectIds: readonly string[], projectId: string): Room | null {
  const index = projectIds.indexOf(projectId)
  return index < 0 ? null : (workspaceRooms(layout)[index] ?? null)
}
