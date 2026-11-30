import { approvedLabel, canDecideOnCard, groupColumns, pendingDeps, progressSummary, type BoardTask, type TaskDetail } from './columns'

function task(overrides: Partial<BoardTask>): BoardTask {
  return { id: 'T01', projectId: 'p', title: 't', state: '할 일', docPath: 'd.md', deps: [], ...overrides }
}

describe('보드 열', () => {
  it('7개 상태를 4개 열로 묶는다', () => {
    const states = ['할 일', '질문 있음', '선행 대기', '진행 중', '막힘', '리뷰 대기', '완료']
    const columns = groupColumns(states.map((state, index) => task({ id: `T0${index}`, state })))

    expect(columns.map((column) => [column.definition.title, column.tasks.map((item) => item.state)])).toEqual([
      ['할 일', ['질문 있음', '선행 대기', '할 일']],
      ['진행 중', ['막힘', '진행 중']],
      ['리뷰 대기', ['리뷰 대기']],
      ['완료', ['완료']],
    ])
  })

  it('완료는 최근 승인이 위로, 리뷰 대기는 오래 기다린 것이 위로 온다', () => {
    const columns = groupColumns([
      task({ id: 'A', state: '완료', waitingSince: 1 }),
      task({ id: 'B', state: '완료', waitingSince: 9 }),
      task({ id: 'C', state: '리뷰 대기', waitingSince: 9 }),
      task({ id: 'D', state: '리뷰 대기', waitingSince: 1 }),
    ])

    expect(columns[3]?.tasks.map((item) => item.id)).toEqual(['B', 'A'])
    expect(columns[2]?.tasks.map((item) => item.id)).toEqual(['D', 'C'])
  })

  it('머리 요약에 완료 수와 주의가 필요한 개수를 적는다', () => {
    const tasks = [task({ state: '완료' }), task({ state: '리뷰 대기' }), task({ state: '리뷰 대기' }), task({ state: '질문 있음' }), task({ state: '막힘' }), task({ state: '할 일' })]

    expect(progressSummary(tasks)).toBe('6개 중 1개 완료 · 리뷰 대기 2 · 질문 1 · 막힘 1')
  })

  it('끝나지 않은 선행 업무만 기다리는 업무로 센다', () => {
    const result = pendingDeps(task({ deps: [{ id: 'T09', state: '진행 중' }, { id: 'T08', state: '완료' }] }))

    expect(result.map((dep) => dep.id)).toEqual(['T09'])
  })

  it('검증됨이고 트리가 같을 때만 카드에서 바로 결정한다', () => {
    const same = { tree: { same: true } } as TaskDetail
    const different = { tree: { same: false } } as TaskDetail

    expect(canDecideOnCard(task({ state: '리뷰 대기', grade: 'verified' }), same)).toBe(true)
    expect(canDecideOnCard(task({ state: '리뷰 대기', grade: 'verified' }), different)).toBe(false)
    expect(canDecideOnCard(task({ state: '리뷰 대기', grade: 'verified' }), undefined)).toBe(false)
    expect(canDecideOnCard(task({ state: '리뷰 대기', grade: 'insufficient' }), same)).toBe(false)
    expect(canDecideOnCard(task({ state: '진행 중', grade: 'verified' }), same)).toBe(false)
  })

  it('승인 시각을 오늘 · 어제 · N일 전으로 적는다', () => {
    const now = new Date(2026, 11, 1, 15, 0)

    expect(approvedLabel(new Date(2026, 11, 1, 9, 30).getTime(), now)).toBe('오늘 오전 9:30 승인')
    expect(approvedLabel(new Date(2026, 10, 30, 23, 0).getTime(), now)).toBe('어제 승인')
    expect(approvedLabel(new Date(2026, 10, 28, 10, 0).getTime(), now)).toBe('3일 전 승인')
    expect(approvedLabel(null, now)).toBeNull()
  })
})
