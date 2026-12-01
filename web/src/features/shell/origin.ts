export interface DetailOrigin {
  label: string
  to: string
}

export function originState(label: string, to: string): { origin: DetailOrigin } {
  return { origin: { label, to } }
}

export function readOrigin(state: unknown): DetailOrigin | null {
  if (typeof state !== 'object' || state === null || !('origin' in state)) {
    return null
  }
  const origin = state.origin
  if (typeof origin !== 'object' || origin === null) {
    return null
  }
  const label: unknown = 'label' in origin ? origin.label : undefined
  const to: unknown = 'to' in origin ? origin.to : undefined
  if (typeof label !== 'string' || typeof to !== 'string' || !isSameOriginPath(to)) {
    return null
  }
  return { label, to }
}

function isSameOriginPath(to: string): boolean {
  return to.startsWith('/') && !to.startsWith('//') && !to.startsWith('/\\')
}
