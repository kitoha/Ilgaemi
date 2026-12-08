import { withCopula, withObjectParticle, withSubjectParticle, withTopicParticle } from './particle'

describe('업무 번호 뒤의 조사', () => {
  it('숫자를 읽는 소리에 받침이 있는지에 따라 고른다', () => {
    expect(['T40', 'T41', 'T42', 'T43', 'T44', 'T45', 'T46', 'T47', 'T48', 'T49'].map(withObjectParticle)).toEqual([
      'T40을', 'T41을', 'T42를', 'T43을', 'T44를', 'T45를', 'T46을', 'T47을', 'T48을', 'T49를',
    ])
    expect(withSubjectParticle('T09')).toBe('T09가')
    expect(withSubjectParticle('T01')).toBe('T01이')
  })

  it('보조사와 서술격 조사도 받침에 맞춘다', () => {
    expect(['T12', 'T13'].map(withTopicParticle)).toEqual(['T12는', 'T13은'])
    expect(['T41', 'T42'].map(withCopula)).toEqual(['T41이에요', 'T42예요'])
  })
})
