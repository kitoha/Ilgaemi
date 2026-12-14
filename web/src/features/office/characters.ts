export type Character = 'cat' | 'shiba' | 'penguin'
export type Facing = 'down' | 'up' | 'left' | 'right'

export const characters: readonly Character[] = ['cat', 'shiba', 'penguin']

export const walkCycle = [0, 1, 0, 2] as const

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
  gaze?: Facing | null
}

export function spriteFor(input: PoseInput): SpriteChoice {
  if (input.moving) {
    const step = walkCycle[Math.floor(input.clock) % walkCycle.length] ?? 0
    const frame = step === 0 ? 'idle' : `walk_${step}`
    return { name: `${input.character}_${input.facing}_${frame}`, flip: false, bounce: 0 }
  }
  if (input.working) {
    const glancesSideways = input.character !== 'penguin'
    return { name: `${input.character}_work`, flip: glancesSideways && input.gaze === 'right', bounce: 0 }
  }
  if (input.gaze) {
    return { name: `${input.character}_${input.gaze}_idle`, flip: false, bounce: 0 }
  }
  return { name: `${input.character}_idle`, flip: false, bounce: 0 }
}
