export type HistoryFilterCode = 'all' | 'director' | 'failed' | 'approved'

export interface SummaryLine {
  label: string
  text: string
}

export interface HistoryItem {
  id: number
  at: number
  actor: string
  role: string | null
  taskId: string
  taskTitle: string | null
  from: string
  to: string
  kind: string
  lines: SummaryLine[]
  commit: string | null
  grade: string | null
  gradeReason: string | null
}

export type HistoryCounts = Record<HistoryFilterCode, number>

export interface HistoryData {
  items: HistoryItem[]
  counts: HistoryCounts
  error: string | null
}

export const filterDefinitions: readonly { code: HistoryFilterCode; label: string }[] = [
  { code: 'all', label: '전체' },
  { code: 'director', label: '디렉터가 볼 것' },
  { code: 'failed', label: '실패·근거 부족' },
  { code: 'approved', label: '승인' },
]

export const historyDays = 7

function countOf(value: unknown): number {
  return typeof value === 'number' && Number.isFinite(value) ? value : 0
}

function isItem(value: unknown): value is HistoryItem {
  if (typeof value !== 'object' || value === null) {
    return false
  }
  const entry = value as Partial<HistoryItem>
  return typeof entry.id === 'number' && typeof entry.at === 'number' && typeof entry.taskId === 'string' && typeof entry.to === 'string'
}

export function readHistory(data: unknown): HistoryData {
  const report = (data ?? {}) as { items?: unknown; counts?: unknown; error?: unknown }
  const counts = (typeof report.counts === 'object' && report.counts !== null ? report.counts : {}) as Record<string, unknown>
  return {
    items: Array.isArray(report.items)
      ? report.items.filter(isItem).map((entry) => ({ ...entry, lines: Array.isArray(entry.lines) ? entry.lines : [] }))
      : [],
    counts: { all: countOf(counts.all), director: countOf(counts.director), failed: countOf(counts.failed), approved: countOf(counts.approved) },
    error: typeof report.error === 'string' ? report.error : null,
  }
}

const dayFormat = new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric' })
const clockFormat = new Intl.DateTimeFormat('ko-KR', { hour: 'numeric', minute: '2-digit', hour12: true })

function startOfDay(date: Date): number {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime()
}

export function dayLabel(date: Date, now: Date): string {
  const base = dayFormat.format(date)
  const daysAgo = Math.round((startOfDay(now) - startOfDay(date)) / 86_400_000)
  if (daysAgo === 0) {
    return `오늘 · ${base}`
  }
  return daysAgo === 1 ? `어제 · ${base}` : base
}

export function timeLabel(at: number): string {
  return clockFormat.format(new Date(at))
}

export interface DayGroup {
  key: number
  label: string
  items: HistoryItem[]
}

export function groupByDay(items: readonly HistoryItem[], now: Date): DayGroup[] {
  const groups: DayGroup[] = []
  for (const entry of items) {
    const date = new Date(entry.at)
    const key = startOfDay(date)
    const last = groups[groups.length - 1]
    if (last !== undefined && last.key === key) {
      last.items.push(entry)
    } else {
      groups.push({ key, label: dayLabel(date, now), items: [entry] })
    }
  }
  return groups
}

export function historySummary(counts: HistoryCounts, days: number): string {
  if (counts.all === 0) {
    return `최근 ${days}일 동안 기록이 없어요.`
  }
  return `최근 ${days}일 기록 ${counts.all}건, 승인 ${counts.approved}건.`
}

export function actorLabel(entry: Pick<HistoryItem, 'actor' | 'role'>): string {
  if (entry.actor === 'director') {
    return '디렉터'
  }
  return entry.role ? `${entry.role} 개미` : '개미'
}

export interface RecordLine {
  label: string
  text: string
  commit: string | null
}

export function recordLines(entry: Pick<HistoryItem, 'lines' | 'commit'>): RecordLine[] {
  return entry.lines.map((line) => ({ ...line, commit: line.label === '해결' ? entry.commit : null }))
}

export type HistoryTone = 'question' | 'blocked' | 'review' | 'warn' | 'done' | 'neutral'

const gradeBadges: Record<string, { label: string; tone: HistoryTone }> = {
  verified: { label: '검사 통과', tone: 'done' },
  insufficient: { label: '근거 부족', tone: 'warn' },
  failed: { label: '실패', tone: 'blocked' },
}

export function historyGrade(entry: Pick<HistoryItem, 'grade'>): { label: string; tone: HistoryTone } | null {
  return entry.grade === null ? null : (gradeBadges[entry.grade] ?? null)
}
