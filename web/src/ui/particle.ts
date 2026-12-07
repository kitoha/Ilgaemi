const DIGITS_ENDING_IN_CONSONANT = new Set(['0', '1', '3', '6', '7', '8'])

function endsInConsonant(word: string): boolean {
  return DIGITS_ENDING_IN_CONSONANT.has(word.slice(-1))
}

export const withObjectParticle = (word: string) => `${word}${endsInConsonant(word) ? '을' : '를'}`

export const withSubjectParticle = (word: string) => `${word}${endsInConsonant(word) ? '이' : '가'}`

export const withTopicParticle = (word: string) => `${word}${endsInConsonant(word) ? '은' : '는'}`

export const withCopula = (word: string) => `${word}${endsInConsonant(word) ? '이에요' : '예요'}`
