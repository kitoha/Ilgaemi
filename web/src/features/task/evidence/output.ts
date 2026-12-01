const ansiSequence = /\u001b\[[0-9;?]*[ -/]*[@-~]/g
const TAIL_LIMIT = 64 * 1024

export function cleanOutput(raw: string | null | undefined, reason: string | null | undefined): { text: string; truncated: boolean } | null {
  if (raw === null || raw === undefined) {
    return null
  }
  let text = raw
  if (reason !== null && reason !== undefined && text.startsWith(`${reason}\n`)) {
    text = text.slice(reason.length + 1)
  }
  const truncated = text.length >= TAIL_LIMIT
  text = text.replace(ansiSequence, '').trimEnd()
  return text === '' ? null : { text, truncated }
}
