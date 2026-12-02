import { approvalGate, buildTimeline, formatMoment, machineLine } from './detail'
import { taskDetail } from '../../test/taskDetail'

describe('승인 조건', () => {
  it('검증됨이고 검증한 트리가 지금 트리와 같을 때만 승인할 수 있다', () => {
    const gate = approvalGate(taskDetail())

    expect(gate).toMatchObject({ visible: true, allowed: true, reason: null, sameTree: '3f9a1c2' })
  })

  it('검증 뒤 트리가 바뀌었으면 막고 이유를 말한다', () => {
    const gate = approvalGate(taskDetail({ tree: { verified: 'aaa', current: 'bbb', same: false } }))

    expect(gate.allowed).toBe(false)
    expect(gate.reason).toContain('검증한 뒤 파일이 바뀌었어요')
  })

  it.each([
    ['insufficient', '근거'],
    ['failed', '실패'],
    ['none', '검증하지 않았어요'],
  ])('%s 등급이면 막는다', (grade, expected) => {
    const gate = approvalGate(taskDetail({ grade }))

    expect(gate.allowed).toBe(false)
    expect(gate.reason).toContain(expected)
  })

  it('업무 폴더를 못 정했으면 서버가 준 이유로 막는다', () => {
    const folderProblem = '이 업무의 승인 근거를 확인할 작업 폴더를 찾지 못했어요.'

    const gate = approvalGate(taskDetail({ grade: null, tree: { verified: null, current: null, same: false, folderProblem } }))

    expect(gate.allowed).toBe(false)
    expect(gate.reason).toBe(folderProblem)
  })

  it('근거 부족 이유는 실제 등급과 같은 말이다', () => {
    expect(approvalGate(taskDetail({ grade: 'insufficient' })).reason).toBe('근거 부족이라 승인할 수 없어요.')
  })

  it('끝나지 않은 검증이 있으면 검증 중이라고 말하고 승인을 막는다', () => {
    const gate = approvalGate(
      taskDetail({
        grade: 'verified',
        verifications: [{ id: 'v2', kind: 'full', grade: 'none', treeHash: 'x', exitCode: null, testCount: null, startedAt: 5, finishedAt: null }],
      }),
    )

    expect(gate).toMatchObject({ allowed: false, verifying: true })
    expect(gate.reason).toContain('검증 중')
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

    expect(timeline.map((entry) => entry.title)).toEqual(['착수', '전체 검증 통과', '퇴근 · 리뷰 대기'])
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

  it('빠른 검증이 도는 것은 등급 줄을 바꾸지 않고 승인도 막지 않는다', () => {
    const detail = taskDetail({ gradeVerificationId: 'v1', verifications: [unfinished('v2', 'fast'), run('v1', 'full', 'verified', 18, 10)] })

    expect(machineLine(detail)).toBe('검증됨 · 테스트 18개')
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
