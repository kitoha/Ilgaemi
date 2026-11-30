import { formatAgo, formatDuration, shortSessionId } from './format'

describe('formatDuration', () => {
  it.each([
    [30_000, '1분 미만'],
    [38 * 60_000, '38분'],
    [60 * 60_000, '1시간'],
    [64 * 60_000, '1시간 4분'],
    [-5, '1분 미만'],
  ])('%i ms는 %s', (milliseconds, expected) => {
    expect(formatDuration(milliseconds)).toBe(expected)
  })
})

describe('formatAgo', () => {
  const now = new Date('2026-11-30T12:00:00Z')

  it.each([
    ['2026-11-30T11:59:55Z', '방금'],
    ['2026-11-30T11:59:48Z', '12초 전'],
    ['2026-11-30T11:57:00Z', '3분 전'],
    ['2026-11-30T09:00:00Z', '3시간 전'],
    ['2026-11-28T12:00:00Z', '2일 전'],
    ['2026-11-30T12:00:30Z', '방금'],
  ])('%s는 %s', (from, expected) => {
    expect(formatAgo(from, now)).toBe(expected)
  })
})

describe('shortSessionId', () => {
  it('앞 여섯 글자만 보인다', () => {
    expect(shortSessionId('200bf70a-6653-4dcf')).toBe('200bf7')
  })
})
