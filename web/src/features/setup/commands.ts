export type ParsedCommand = { argv: string[] } | { error: string }

const unclosedQuoteMessage = '따옴표를 닫아 주세요.'
const shellOperatorMessage = '명령 하나만 적어 주세요. 셸을 거치지 않아서 &&, ||, |, ; 는 쓸 수 없어요.'
const shellOperators = new Set(['&&', '||', '|', ';'])
const plainWord = /^[^\s'"\\;|&]+$/

export function parseCommand(line: string): ParsedCommand {
  const argv: string[] = []
  let word = ''
  let started = false
  let quoted = false
  let quote: string | null = null

  function finishWord(): boolean {
    if (!started) {
      return true
    }
    if (!quoted && shellOperators.has(word)) {
      return false
    }
    argv.push(word)
    word = ''
    started = false
    quoted = false
    return true
  }

  for (let index = 0; index < line.length; index += 1) {
    const char = line.charAt(index)
    if (quote !== null) {
      if (char === quote) {
        quote = null
      } else if (char === '\\' && quote === '"' && (line[index + 1] === '"' || line[index + 1] === '\\')) {
        index += 1
        word += line.charAt(index)
      } else {
        word += char
      }
    } else if (char === '"' || char === "'") {
      quote = char
      started = true
      quoted = true
    } else if (char === '\\' && index + 1 < line.length) {
      index += 1
      word += line.charAt(index)
      started = true
      quoted = true
    } else if (/\s/.test(char)) {
      if (!finishWord()) {
        return { error: shellOperatorMessage }
      }
    } else {
      word += char
      started = true
    }
  }

  if (quote !== null) {
    return { error: unclosedQuoteMessage }
  }
  return finishWord() ? { argv } : { error: shellOperatorMessage }
}

function quoteWord(word: string): string {
  return plainWord.test(word) ? word : `'${word.replaceAll("'", `'\\''`)}'`
}

export function formatCommand(argv: readonly string[]): string {
  return argv.map(quoteWord).join(' ')
}
