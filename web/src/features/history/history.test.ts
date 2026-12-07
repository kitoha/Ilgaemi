import { actorLabel, dayLabel, filterDefinitions, groupByDay, historyGrade, historySummary, readHistory, recordLines, timeLabel, type HistoryItem } from './history'

function item(overrides: Partial<HistoryItem>): HistoryItem {
  return {
    id: 1,
    at: new Date(2026, 10, 29, 9, 30).getTime(),
    actor: 'director',
    role: null,
    taskId: 'T08',
    taskTitle: '실제 훅 입력 고정 파일 수집',
    from: '리뷰 대기',
    to: '완료',
    kind: 'approved',
    lines: [],
    commit: null,
    grade: null,
    gradeReason: null,
    ...overrides,
  }
}

const now = new Date(2026, 10, 29, 15, 0)

describe('업무 기록 데이터', () => {
  it('서버 응답에서 목록과 개수를 읽고, 모양이 틀리면 빈 값으로 읽는다', () => {
    const data = readHistory({ items: [item({})], counts: { all: 9, director: 4, failed: 2, approved: 4 }, error: null })
    expect(data.items).toHaveLength(1)
    expect(data.counts).toEqual({ all: 9, director: 4, failed: 2, approved: 4 })
    expect(data.error).toBeNull()

    expect(readHistory(undefined)).toEqual({ items: [], counts: { all: 0, director: 0, failed: 0, approved: 0 }, error: null })
    expect(readHistory({ items: 'x', counts: { all: 'x' }, error: 3 }).items).toEqual([])
  })

  it('필터 4개를 시안 순서와 이름대로 둔다', () => {
    expect(filterDefinitions.map((filter) => [filter.code, filter.label])).toEqual([
      ['all', '전체'],
      ['director', '디렉터가 볼 것'],
      ['failed', '실패·근거 부족'],
      ['approved', '승인'],
    ])
  })

  it('날짜 이름은 오늘·어제를 앞세우고 나머지는 월일만 쓴다', () => {
    expect(dayLabel(new Date(2026, 10, 29, 1, 0), now)).toBe('오늘 · 11월 29일')
    expect(dayLabel(new Date(2026, 10, 28, 23, 0), now)).toBe('어제 · 11월 28일')
    expect(dayLabel(new Date(2026, 10, 27, 12, 0), now)).toBe('11월 27일')
  })

  it('시각은 오전·오후로 보인다', () => {
    expect(timeLabel(new Date(2026, 10, 29, 9, 30).getTime())).toBe('오전 9:30')
    expect(timeLabel(new Date(2026, 10, 28, 18, 10).getTime())).toBe('오후 6:10')
  })

  it('날짜별로 묶고 묶음 순서와 안쪽 순서는 서버가 준 대로 둔다', () => {
    const groups = groupByDay(
      [
        item({ id: 3, at: new Date(2026, 10, 29, 9, 30).getTime() }),
        item({ id: 2, at: new Date(2026, 10, 29, 8, 40).getTime() }),
        item({ id: 1, at: new Date(2026, 10, 28, 18, 10).getTime() }),
      ],
      now,
    )
    expect(groups.map((group) => [group.label, group.items.map((entry) => entry.id)])).toEqual([
      ['오늘 · 11월 29일', [3, 2]],
      ['어제 · 11월 28일', [1]],
    ])
  })

  it('머리 요약은 기록 건수와 승인 건수를 보인다', () => {
    expect(historySummary({ all: 9, director: 4, failed: 2, approved: 4 }, 7)).toBe('최근 7일 기록 9건, 승인 4건.')
    expect(historySummary({ all: 0, director: 0, failed: 0, approved: 0 }, 7)).toBe('최근 7일 동안 기록이 없어요.')
  })

  it('누가 했는지는 디렉터와 역할 개미로 보인다', () => {
    expect(actorLabel(item({ actor: 'director' }))).toBe('디렉터')
    expect(actorLabel(item({ actor: 'session', role: '백엔드' }))).toBe('백엔드 개미')
    expect(actorLabel(item({ actor: 'session', role: null }))).toBe('개미')
  })

  it('해결 줄 끝에 커밋을 붙이고 요약 줄이 없으면 빈 목록이다', () => {
    expect(
      recordLines(item({ lines: [{ label: '해결', text: 'events를 묶어 저장' }, { label: '확인', text: '테스트 통과' }], commit: 'a1b2c3d' })),
    ).toEqual([
      { label: '해결', text: 'events를 묶어 저장', commit: 'a1b2c3d' },
      { label: '확인', text: '테스트 통과', commit: null },
    ])
    expect(recordLines(item({ lines: [], commit: 'a1b2c3d' }))).toEqual([])
  })

  it('검증 등급은 검증됨·근거 부족·실패로 보이고 등급이 없으면 보이지 않는다', () => {
    expect(historyGrade(item({ grade: 'verified' }))).toEqual({ label: '검사 통과', tone: 'done' })
    expect(historyGrade(item({ grade: 'insufficient' }))).toEqual({ label: '근거 부족', tone: 'warn' })
    expect(historyGrade(item({ grade: 'failed' }))).toEqual({ label: '실패', tone: 'blocked' })
    expect(historyGrade(item({ grade: null }))).toBeNull()
  })
})
