import { approvalGate, buildTimeline, formatMoment, machineLine } from './detail'
import { taskDetail } from '../../test/taskDetail'

describe('승인 조건', () => {
  it('서버가 막지 않으면 승인할 수 있고 검증한 트리를 보인다', () => {
    const gate = approvalGate(taskDetail())

    expect(gate).toMatchObject({ visible: true, allowed: true, reason: null, sameTree: '3f9a1c2', newTestBaseline: null })
  })

  it('서버가 준 이유로 막고 화면에서 다시 판단하지 않는다', () => {
    const gate = approvalGate(taskDetail({ grade: 'verified', task: { approval: { blockedReason: '검증이 실패해서 승인할 수 없어요.' } } }))

    expect(gate).toMatchObject({ visible: true, allowed: false, reason: '검증이 실패해서 승인할 수 없어요.', sameTree: null })
  })

  it('테스트 수가 줄어든 근거 부족은 서버가 허용하면 새 기준 개수와 함께 승인할 수 있다', () => {
    const gate = approvalGate(taskDetail({ grade: 'insufficient', task: { approval: { blockedReason: null, newTestBaseline: 3 } } }))

    expect(gate).toMatchObject({ allowed: true, sameTree: null, newTestBaseline: 3 })
  })

  it('서버의 판단이 없으면 승인할 수 없다', () => {
    expect(approvalGate(taskDetail({ task: { approval: null } })).allowed).toBe(false)
  })

  it('리뷰 대기가 아니면 승인 버튼 자체를 보이지 않는다', () => {
    expect(approvalGate(taskDetail({ state: '진행 중' })).visible).toBe(false)
  })
})

describe('진행 기록', () => {
  const at = (hour: number) => new Date(2026, 11, 1, hour, 0).getTime()

  it('전이와 검증을 시간 순서로 합치고 제목을 사람이 읽는 말로 바꾼다', () => {
    const timeline = buildTimeline(
      taskDetail({
        transitions: [
          { from: '진행 중', to: '리뷰 대기', actor: 'ant', reason: '기록 형식 검사 통과', at: at(9) },
          { from: '할 일', to: '진행 중', actor: 'ant', reason: null, at: at(6) },
        ],
        verifications: [
          { id: 'v1', kind: 'full', grade: 'verified', treeHash: 'x', exitCode: 0, testCount: 18, startedAt: at(8), finishedAt: at(8) + 1000 },
        ],
      }),
    )

    expect(timeline.map((entry) => entry.title)).toEqual(['착수', '전체 검증 통과', '퇴근 · 판정 대기'])
    expect(timeline[1]?.text).toBe('테스트 18개')
    expect(timeline[2]?.tone).toBe('review')
  })

  it('디렉터의 답변과 반려, 수동 전이를 구분한다', () => {
    const timeline = buildTimeline(
      taskDetail({
        transitions: [
          { from: '리뷰 대기', to: '할 일', actor: 'director', reason: '테스트가 없어요', at: at(12) },
          { from: '질문 있음', to: '할 일', actor: 'director', reason: '2번으로 가요', at: at(11) },
          { from: '진행 중', to: '리뷰 대기', actor: 'manual', reason: null, at: at(10) },
        ],
      }),
    )

    expect(timeline.map((entry) => entry.title)).toEqual(['문서에서 직접 바꿈', '답변', '반려'])
  })

  it('할 일로 돌아간 전이 가운데 리뷰 대기에서 온 것만 반려라고 부른다', () => {
    const timeline = buildTimeline(
      taskDetail({
        transitions: [
          { from: '막힘', to: '할 일', actor: 'director', reason: '범위를 줄여요', at: at(12) },
          { from: '리뷰 대기', to: '할 일', actor: 'director', reason: '테스트가 없어요', at: at(11) },
        ],
      }),
    )

    expect(timeline.map((entry) => entry.title)).toEqual(['반려', '답변'])
  })
})

describe('기계 확인 줄', () => {
  const run = (id: string, kind: string, grade: string, testCount: number, startedAt: number) => ({
    id,
    kind,
    grade,
    treeHash: 'x',
    exitCode: 0,
    testCount,
    startedAt,
    finishedAt: startedAt + 1,
  })
  const unfinished = (id: string, kind: string) => ({ id, kind, grade: 'none', treeHash: 'x', exitCode: null, testCount: null, startedAt: 50, finishedAt: null })

  it('나중에 돈 빠른 검증이 아니라 등급을 정한 전체 검증의 결과와 테스트 수를 말한다', () => {
    const line = machineLine(
      taskDetail({
        grade: 'insufficient',
        gradeVerificationId: 'v1',
        verifications: [run('v2', 'fast', 'verified', 3, 20), run('v1', 'full', 'insufficient', 5, 10)],
      }),
    )

    expect(line).toBe('근거 부족 · 테스트 5개')
  })

  it('빠른 검증만 있으면 전체 검증을 하지 않았다고 말한다', () => {
    expect(machineLine(taskDetail({ grade: null, verifications: [run('v1', 'fast', 'verified', 3, 10)] }))).toBe('아직 전체 검증을 하지 않았어요')
  })

  it('전체 검증이 업무 폴더 밖에만 있으면 업무 폴더의 기록이 없다고 말한다', () => {
    expect(machineLine(taskDetail({ grade: null, verifications: [run('v1', 'full', 'verified', 3, 10)] }))).toBe('업무 폴더의 전체 검증 기록이 없어요')
  })

  it('전체 검증이 끝나지 않았으면 검증 중이라고 말한다', () => {
    const line = machineLine(taskDetail({ gradeVerificationId: 'v1', verifications: [unfinished('v2', 'full'), run('v1', 'full', 'insufficient', 17, 10)] }))

    expect(line).toBe('검증 중')
  })

  it('빠른 검증이 도는 것은 등급 줄을 바꾸지 않고 검증 중으로 보지 않는다', () => {
    const detail = taskDetail({ gradeVerificationId: 'v1', verifications: [unfinished('v2', 'fast'), run('v1', 'full', 'verified', 18, 10)] })

    expect(machineLine(detail)).toBe('검사 통과 · 테스트 18개')
    expect(approvalGate(detail)).toMatchObject({ allowed: true, verifying: false })
  })

  it('검증이 없으면 없다고 말한다', () => {
    expect(machineLine(taskDetail())).toBe('아직 검증하지 않았어요')
  })
})

describe('시각 표기', () => {
  it('오늘과 어제는 말로, 그 밖에는 날짜로 쓴다', () => {
    const now = new Date(2026, 11, 2, 15, 0)

    expect(formatMoment(new Date(2026, 11, 2, 6, 2).getTime(), now)).toBe('오늘 오전 6:02')
    expect(formatMoment(new Date(2026, 11, 1, 22, 40).getTime(), now)).toBe('어제 오후 10:40')
    expect(formatMoment(new Date(2026, 10, 28, 9, 5).getTime(), now)).toBe('11월 28일 오전 9:05')
  })
})
