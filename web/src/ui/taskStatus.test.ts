import { mostSpecificStatus, taskStatus } from './taskStatus'

describe('상태 이름', () => {
  it.each([
    ['할 일', '할 일', null],
    ['선행 대기', '할 일', '대기'],
    ['질문 있음', '할 일', '질문'],
    ['진행 중', '하는 중', null],
    ['막힘', '하는 중', '막힘'],
    ['리뷰 대기', '판정 대기', null],
    ['완료', '끝', null],
  ])('저장 상태 %s는 %s로 보이고 덧붙는 배지는 %s다', (state, name, badge) => {
    expect(taskStatus(state).name).toBe(name)
    expect(taskStatus(state).badge?.label ?? null).toBe(badge)
  })

  it('한 칸에 하나만 보일 때는 덧붙는 배지가 이름보다 먼저다', () => {
    expect(mostSpecificStatus('질문 있음')).toEqual({ label: '질문', tone: 'question' })
    expect(mostSpecificStatus('리뷰 대기')).toEqual({ label: '판정 대기', tone: 'review' })
  })

  it('모르는 상태는 그대로 보인다', () => {
    expect(mostSpecificStatus('이상한 값')).toEqual({ label: '이상한 값', tone: 'neutral' })
  })
})
