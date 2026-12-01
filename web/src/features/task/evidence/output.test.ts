import { cleanOutput } from './output'

describe('검증 출력', () => {
  it('색 코드를 지우고 근거 부족 이유 줄은 본문에서 뺀다', () => {
    const output = cleanOutput('테스트 수가 줄어듦\n\u001b[31mFAILED\u001b[0m\n', '테스트 수가 줄어듦')

    expect(output).toEqual({ text: 'FAILED', truncated: false })
  })

  it('64KB를 채웠으면 잘린 것으로 본다', () => {
    expect(cleanOutput('x'.repeat(64 * 1024), null)?.truncated).toBe(true)
  })

  it('비었으면 없다고 한다', () => {
    expect(cleanOutput(null, null)).toBeNull()
    expect(cleanOutput('  \n', null)).toBeNull()
  })
})
