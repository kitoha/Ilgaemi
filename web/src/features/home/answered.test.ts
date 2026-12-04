import { answeredMessage } from './answered'

describe('답한 뒤 안내', () => {
  it('업무 번호 끝 숫자에 맞는 조사를 붙인다', () => {
    expect(answeredMessage('T12', '할 일')).toBe('답했어요. T12는 할 일로 돌아갔어요.')
    expect(answeredMessage('T13', '선행 대기')).toBe('답했어요. T13은 할 일로 돌아갔어요.')
  })

  it('할 일로 돌아가지 않았으면 답한 것만 알린다', () => {
    expect(answeredMessage('T12', '진행 중')).toBe('답했어요.')
  })
})
