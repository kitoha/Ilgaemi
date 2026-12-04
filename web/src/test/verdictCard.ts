import type { TaskDetail } from '../features/board/columns'
import type { VerdictCard } from '../features/verdict/verdict'

export function verdictCardOf(detail: TaskDetail, overrides: Partial<VerdictCard> = {}): VerdictCard {
  const { task, tree } = detail
  const reviewing = task.state === '리뷰 대기'
  const blockedReason = reviewing ? (task.approval?.blockedReason ?? null) : '판정 대기가 아니에요'
  const gradeRecord = detail.verifications.find((record) => record.id === detail.gradeVerificationId)
  return {
    task,
    solutions: [{ text: 'events와 sessions를 한 트랜잭션으로 묶어 저장', commit: 'a1b2c3d' }],
    confirmations: ['고정 파일 6개 재생 계약 테스트 통과'],
    review: null,
    next: [],
    changes: { areas: [], total: 0 },
    evidence: {
      grade: task.grade ?? null,
      testCount: gradeRecord?.testCount ?? null,
      verifiedTree: tree.verified ?? null,
      currentTree: tree.current ?? null,
      treeSame: tree.same,
    },
    approvable: reviewing && task.approval != null && blockedReason === null,
    blockedReason,
    ...overrides,
  }
}
