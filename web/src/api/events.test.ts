import { parseStreamEvent, streamEventNames } from './events'

describe('parseStreamEvent', () => {
  it('setup.updated는 빈 객체를 받아 데이터 없이 통과시킨다', () => {
    expect(streamEventNames).toContain('setup.updated')
    expect(parseStreamEvent('setup.updated', '{}')).toEqual({ name: 'setup.updated', data: null })
  })

  it('모르는 이벤트는 버린다', () => {
    expect(parseStreamEvent('setup.unknown', '{}')).toBeNull()
  })
})
