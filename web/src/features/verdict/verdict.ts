import type { components } from '../../api/schema'

export type VerdictCard = components['schemas']['VerdictCard']
export type NextTaskDraft = components['schemas']['NextTaskDraft']

export type CheckTone = 'done' | 'warn' | 'blocked'

export interface CheckLine {
  key: 'grade' | 'tree' | 'review'
  tone: CheckTone
  text: string
  detail: string | null
}

export const checkSymbols: Record<CheckTone, string> = { done: '✓', warn: '!', blocked: '✕' }

const SHORT_TREE_LENGTH = 7

function gradeLine({ evidence }: VerdictCard): CheckLine {
  const count = evidence.testCount == null ? '' : ` · 테스트 ${evidence.testCount}개`
  const line = (tone: CheckTone, text: string): CheckLine => ({ key: 'grade', tone, text, detail: tone === 'done' ? null : (evidence.gradeReason ?? null) })
  if (evidence.grade === 'verified') {
    return line('done', `전체 검사 통과${count}`)
  }
  if (evidence.grade === 'insufficient') {
    return line('warn', `근거 부족${count}`)
  }
  if (evidence.grade === 'failed') {
    return line('blocked', `전체 검사 실패${count}`)
  }
  return line('warn', '아직 전체 검사를 하지 않았어요')
}

function treeLine({ evidence }: VerdictCard): CheckLine {
  const line = (tone: CheckTone, text: string): CheckLine => ({ key: 'tree', tone, text, detail: null })
  if (evidence.folderProblem) {
    return line('warn', evidence.folderProblem)
  }
  if (!evidence.verifiedTree) {
    return line('warn', '검사한 코드가 없어요')
  }
  if (evidence.treeSame) {
    return line('done', `검사한 코드와 지금 코드가 같아요 · ${evidence.verifiedTree.slice(0, SHORT_TREE_LENGTH)}`)
  }
  return line('warn', '검사한 뒤 코드가 바뀌었어요')
}

function reviewLine({ review }: VerdictCard): CheckLine {
  if (review == null || review.length === 0) {
    return { key: 'review', tone: 'warn', text: '검토 개미 의견이 없어요', detail: null }
  }
  return { key: 'review', tone: 'done', text: '검토 개미 의견 있음', detail: review.join(' · ') }
}

export function checkLines(card: VerdictCard): CheckLine[] {
  return [gradeLine(card), treeLine(card), reviewLine(card)]
}

export function areaName(path: string): string {
  return path === '.' ? '맨 위 폴더' : path
}
