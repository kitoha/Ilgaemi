import type { Atlas, AtlasFrame } from '../office/atlas'

export type CharacterCode = 'cat' | 'penguin' | 'shiba'

export const characterOptions: readonly { code: CharacterCode; label: string }[] = [
  { code: 'cat', label: '고양이' },
  { code: 'penguin', label: '펭귄' },
  { code: 'shiba', label: '시바' },
]

export interface RoleCharacter {
  projectId: string
  role: string
  character: CharacterCode
  chosen: boolean
  pending: boolean
}

export interface CharacterDecision {
  projectId: string
  role: string
  character: CharacterCode | null
}

export function isCharacterCode(value: unknown): value is CharacterCode {
  return characterOptions.some((option) => option.code === value)
}

export function characterLabel(code: CharacterCode): string {
  return characterOptions.find((option) => option.code === code)?.label ?? code
}

function isRoleCharacter(value: unknown): value is RoleCharacter {
  if (typeof value !== 'object' || value === null) {
    return false
  }
  const entry = value as Partial<RoleCharacter>
  return (
    typeof entry.projectId === 'string' &&
    typeof entry.role === 'string' &&
    isCharacterCode(entry.character) &&
    typeof entry.chosen === 'boolean' &&
    typeof entry.pending === 'boolean'
  )
}

export function readRoleCharacters(data: unknown): RoleCharacter[] {
  const roles = (data as { roles?: unknown } | null | undefined)?.roles
  return Array.isArray(roles) ? roles.filter(isRoleCharacter) : []
}

export function roleKey(projectId: string, role: string): string {
  return `${projectId}\u0000${role}`
}

export function characterOf(roles: readonly RoleCharacter[], projectId: string, role: string | null): CharacterCode | null {
  if (role === null) {
    return null
  }
  return roles.find((entry) => entry.projectId === projectId && entry.role === role)?.character ?? null
}

export function pendingRoles(roles: readonly RoleCharacter[]): RoleCharacter[] {
  return roles.filter((entry) => entry.pending)
}

const FACE_SIZE = 56
const FACE_TOP = 4

export interface FaceStyle {
  backgroundImage: string
  backgroundSize: string
  backgroundPosition: string
}

export function faceStyle(frame: AtlasFrame, atlas: Atlas, imageUrl: string, boxSize: number): FaceStyle {
  const scale = boxSize / FACE_SIZE
  const sourceX = frame.x + (frame.w - FACE_SIZE) / 2
  const sourceY = frame.y + FACE_TOP
  return {
    backgroundImage: `url(${imageUrl})`,
    backgroundSize: `${atlas.size.w * scale}px ${atlas.size.h * scale}px`,
    backgroundPosition: `${-sourceX * scale}px ${-sourceY * scale}px`,
  }
}
