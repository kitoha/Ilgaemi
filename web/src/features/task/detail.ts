import { gradeBadge, type Tone } from '../home/inbox'
import type { TaskDetail } from '../board/columns'

export interface ApprovalGate {
  visible: boolean
  allowed: boolean
  reason: string | null
  sameTree: string | null
  verifying: boolean
}

const SHORT_TREE_LENGTH = 7

export function shortTree(hash: string | null | undefined): string | null {
  return hash ? hash.slice(0, SHORT_TREE_LENGTH) : null
}

const gradeReasons: Record<string, string> = {
  none: '아직 검증하지 않았어요. 검증해야 승인할 수 있어요.',
  failed: '검증이 실패해서 승인할 수 없어요.',
  insufficient: '근거 부족이라 승인할 수 없어요.',
}

const VERIFYING_REASON = '검증 중이에요. 끝나면 승인할 수 있는지 알려 드려요.'

export function fullRuns(detail: TaskDetail): TaskDetail['verifications'] {
  return detail.verifications.filter((verification) => verification.kind === 'full')
}

export function isVerifying(detail: TaskDetail): boolean {
  return fullRuns(detail).some((verification) => verification.finishedAt === null || verification.finishedAt === undefined)
}

export function approvalGate(detail: TaskDetail): ApprovalGate {
  const { task, tree } = detail
  const visible = task.state === '리뷰 대기'
  const grade = task.grade ?? 'none'
  const verifying = isVerifying(detail)
  if (verifying) {
    return { visible, allowed: false, reason: VERIFYING_REASON, sameTree: null, verifying }
  }
  if (tree.folderProblem) {
    return { visible, allowed: false, reason: tree.folderProblem, sameTree: null, verifying }
  }
  if (grade === 'verified' && tree.same) {
    return { visible, allowed: visible, reason: null, sameTree: shortTree(tree.verified), verifying }
  }
  const reason = grade === 'verified' ? '검증한 뒤 파일이 바뀌었어요. 다시 검증해야 승인할 수 있어요.' : (gradeReasons[grade] ?? gradeReasons.none ?? null)
  return { visible, allowed: false, reason, sameTree: null, verifying }
}

export interface TimelineEntry {
  key: string
  at: number
  title: string
  text: string | null
  tone: Tone
}

const stateTones: Record<string, Tone> = {
  '질문 있음': 'question',
  '막힘': 'blocked',
  '리뷰 대기': 'review',
  '완료': 'done',
}

const verificationTones: Record<string, Tone> = {
  verified: 'done',
  failed: 'blocked',
  insufficient: 'warn',
}

const verificationGradeLabels: Record<string, string> = {
  verified: '통과',
  failed: '실패',
  insufficient: '근거 부족',
  none: '결과 없음',
}

type Transition = TaskDetail['transitions'][number]
type Verification = TaskDetail['verifications'][number]

function transitionTitle(transition: Transition): string {
  const { from, to, actor } = transition
  if (actor === 'manual') {
    return '문서에서 직접 바꿈'
  }
  if (to === '진행 중') {
    return from === '막힘' ? '막힘 해결' : '착수'
  }
  if (to === '질문 있음') {
    return '질문 남김'
  }
  if (to === '선행 대기') {
    return '선행 대기'
  }
  if (to === '막힘') {
    return '막힘 보고'
  }
  if (to === '리뷰 대기') {
    return '퇴근 · 리뷰 대기'
  }
  if (to === '완료') {
    return '승인'
  }
  if (to === '할 일') {
    if (actor === 'director') {
      return from === '질문 있음' ? '답변' : '반려'
    }
    if (actor === 'system') {
      return '선행 업무 완료'
    }
  }
  return `${from} → ${to}`
}

function transitionText(transition: Transition): string | null {
  if (transition.actor === 'manual') {
    return transition.reason ?? `${transition.from} → ${transition.to}`
  }
  return transition.reason ?? null
}

function verificationEntry(verification: Verification): TimelineEntry {
  const kind = verification.kind === 'fast' ? '빠른 검증' : '전체 검증'
  const finished = verification.finishedAt !== null && verification.finishedAt !== undefined
  const title = finished ? `${kind} ${verificationGradeLabels[verification.grade] ?? verification.grade}` : `${kind} 중`
  const count = verification.testCount
  return {
    key: `verification-${verification.id}`,
    at: verification.finishedAt ?? verification.startedAt,
    title,
    text: count === null || count === undefined ? null : `테스트 ${count}개`,
    tone: finished ? (verificationTones[verification.grade] ?? 'neutral') : 'neutral',
  }
}

export function buildTimeline(detail: TaskDetail): TimelineEntry[] {
  const transitions = detail.transitions.map((transition, index) => ({
    key: `transition-${index}-${transition.at}`,
    at: transition.at,
    title: transitionTitle(transition),
    text: transitionText(transition),
    tone: transition.actor === 'manual' ? 'neutral' : (stateTones[transition.to] ?? 'neutral'),
  }))
  return [...transitions, ...detail.verifications.map(verificationEntry)].sort((left, right) => left.at - right.at)
}

export function machineLine(detail: TaskDetail): string {
  if (detail.verifications.length === 0) {
    return '아직 검증하지 않았어요'
  }
  if (isVerifying(detail)) {
    return '검증 중'
  }
  const deciding = detail.verifications.find((verification) => verification.id === detail.gradeVerificationId)
  if (deciding === undefined) {
    return fullRuns(detail).length === 0 ? '아직 전체 검증을 하지 않았어요' : '업무 폴더의 전체 검증 기록이 없어요'
  }
  const grade = gradeBadge({ ...detail.task, state: '리뷰 대기', grade: deciding.grade })?.label ?? deciding.grade
  const count = deciding.testCount
  return count === null || count === undefined ? grade : `${grade} · 테스트 ${count}개`
}

const timeFormat = new Intl.DateTimeFormat('ko-KR', { hour: 'numeric', minute: '2-digit', hour12: true })
const dateFormat = new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric' })

export function formatMoment(at: number, now: Date): string {
  const when = new Date(at)
  const startOfDay = (date: Date) => new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime()
  const days = Math.round((startOfDay(now) - startOfDay(when)) / 86_400_000)
  const time = timeFormat.format(when)
  if (days <= 0) {
    return `오늘 ${time}`
  }
  return days === 1 ? `어제 ${time}` : `${dateFormat.format(when)} ${time}`
}
