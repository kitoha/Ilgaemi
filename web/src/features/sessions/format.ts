const SECOND = 1000
const MINUTE = 60 * SECOND
const HOUR = 60 * MINUTE
const DAY = 24 * HOUR

export function formatDuration(milliseconds: number): string {
  const minutes = Math.floor(Math.max(0, milliseconds) / MINUTE)
  if (minutes < 1) {
    return '1분 미만'
  }
  const hours = Math.floor(minutes / 60)
  const rest = minutes % 60
  if (hours === 0) {
    return `${minutes}분`
  }
  return rest === 0 ? `${hours}시간` : `${hours}시간 ${rest}분`
}

export function formatAgo(from: string, now: Date): string {
  const elapsed = Math.max(0, now.getTime() - new Date(from).getTime())
  if (elapsed < 10 * SECOND) {
    return '방금'
  }
  if (elapsed < MINUTE) {
    return `${Math.floor(elapsed / SECOND)}초 전`
  }
  if (elapsed < HOUR) {
    return `${Math.floor(elapsed / MINUTE)}분 전`
  }
  if (elapsed < DAY) {
    return `${Math.floor(elapsed / HOUR)}시간 전`
  }
  return `${Math.floor(elapsed / DAY)}일 전`
}

const clockFormat = new Intl.DateTimeFormat('ko-KR', { hour: 'numeric', minute: '2-digit', hour12: true })

export function formatClock(at: string): string {
  return clockFormat.format(new Date(at))
}

export function shortSessionId(id: string): string {
  return id.slice(0, 6)
}
