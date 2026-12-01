export type Character = 'cat' | 'shiba' | 'penguin'
export type Facing = 'down' | 'up' | 'left' | 'right'

export const characters: readonly Character[] = ['cat', 'shiba', 'penguin']

export const walkCycle = [0, 1, 0, 2] as const

export function characterForRole(role: string | null): Character {
  if (role === null || role === '') {
    return 'cat'
  }
  let hash = 0
  for (const letter of role) {
    hash = (hash * 31 + (letter.codePointAt(0) ?? 0)) >>> 0
  }
  return characters[hash % characters.length] ?? 'cat'
}

export interface SpriteChoice {
  name: string
  flip: boolean
  bounce: number
}

export interface PoseInput {
  character: Character
  facing: Facing
  moving: boolean
  working: boolean
  clock: number
}

export function spriteFor(input: PoseInput): SpriteChoice {
  const step = walkCycle[Math.floor(input.clock) % walkCycle.length] ?? 0
  if (input.character === 'penguin') {
    if (input.moving) {
      const frame = step === 0 ? 'idle' : `walk_${step}`
      return { name: `penguin_${input.facing}_${frame}`, flip: false, bounce: 0 }
    }
    return { name: input.working ? 'penguin_work' : 'penguin_idle', flip: false, bounce: 0 }
  }
  if (input.moving) {
    return { name: `${input.character}_walk`, flip: input.facing === 'right', bounce: step === 0 ? 0 : 2 }
  }
  return { name: `${input.character}_${input.working ? 'work' : 'idle'}`, flip: false, bounce: 0 }
}
