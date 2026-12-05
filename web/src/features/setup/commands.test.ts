import { formatCommand, parseCommand } from './commands'

describe('검사 명령 문자열', () => {
  it.each([
    ['', []],
    ['   ', []],
    ['pnpm test', ['pnpm', 'test']],
    ['  ./gradlew   test  ', ['./gradlew', 'test']],
    ['pytest -k "slow and not db"', ['pytest', '-k', 'slow and not db']],
    ["sh -c 'a && b'", ['sh', '-c', 'a && b']],
    ['echo a\\ b', ['echo', 'a b']],
    ['run ""', ['run', '']],
  ])('%j를 낱말로 나눈다', (line, argv) => {
    expect(parseCommand(line)).toEqual({ argv })
  })

  it('따옴표를 닫지 않으면 알려준다', () => {
    expect(parseCommand('pytest -k "slow')).toEqual({ error: '따옴표를 닫아 주세요.' })
  })

  it.each(['pnpm lint && pnpm test', 'make | tee log', 'a ; b', 'a || b'])('셸 연결 기호가 있는 %j는 받지 않는다', (line) => {
    expect(parseCommand(line)).toEqual({ error: '명령 하나만 적어 주세요. 셸을 거치지 않아서 &&, ||, |, ; 는 쓸 수 없어요.' })
  })

  it('낱말 목록을 다시 읽을 수 있는 문자열로 만든다', () => {
    const argv = ['pytest', '-k', 'slow and not db', "it's", '', '&&', 'a\\b']

    expect(formatCommand(['pnpm', 'test'])).toBe('pnpm test')
    expect(parseCommand(formatCommand(argv))).toEqual({ argv })
  })
})
