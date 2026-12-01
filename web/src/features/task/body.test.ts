import { mergeSameTitle, parseBody, splitSolution, checklistProgress } from './body'

const body = [
  '# 훅 수신',
  '',
  'M1 관찰 · 크기 M',
  '',
  '## 문제',
  '- Claude Code 세션이 무엇을 하는지 기록할 입구가 없다.',
  '',
  '## 해결',
  '- events와 sessions를 한 트랜잭션으로 묶어 저장 · 커밋 a1b2c3d',
  '- 확인: 고정 파일 6개 재생 계약 테스트 통과',
  '```kotlin',
  '@Transactional',
  '## 코드 안의 제목',
  '```',
  '',
  '## 완료 기준',
  '- [x] 원문 저장',
  '- [ ] 항상 200',
  '',
  '## 다음',
  '1. 세션과 업무 연결',
].join('\n')

describe('업무 문서 본문 읽기', () => {
  it('제목 아래 한 줄을 메타로, ## 제목마다 절로 나눈다', () => {
    const parsed = parseBody(body)

    expect(parsed.meta).toBe('M1 관찰 · 크기 M')
    expect(parsed.sections.map((section) => section.title)).toEqual(['문제', '해결', '완료 기준', '다음'])
  })

  it('목록 · 코드 · 체크 목록을 블록으로 나누고 코드 안의 제목은 절로 보지 않는다', () => {
    const [problem, solution, criteria] = parseBody(body).sections

    expect(problem?.blocks).toEqual([{ kind: 'list', items: [{ text: 'Claude Code 세션이 무엇을 하는지 기록할 입구가 없다.', checked: null }] }])
    expect(solution?.blocks.map((block) => block.kind)).toEqual(['list', 'code'])
    expect(solution?.blocks[1]).toEqual({ kind: 'code', text: '@Transactional\n## 코드 안의 제목' })
    expect(criteria?.blocks).toEqual([
      {
        kind: 'list',
        items: [
          { text: '원문 저장', checked: true },
          { text: '항상 200', checked: false },
        ],
      },
    ])
  })

  it('완료 기준 진행을 센다', () => {
    const criteria = parseBody(body).sections[2]

    expect(checklistProgress(criteria?.blocks ?? [])).toEqual({ done: 1, total: 2 })
  })

  it('해결에서 확인 줄을 따로 꺼낸다', () => {
    const solution = parseBody(body).sections[1]
    const split = splitSolution(solution?.blocks ?? [])

    expect(split.confirmation).toBe('고정 파일 6개 재생 계약 테스트 통과')
    expect(split.blocks[0]).toEqual({ kind: 'list', items: [{ text: 'events와 sessions를 한 트랜잭션으로 묶어 저장 · 커밋 a1b2c3d', checked: null }] })
  })

  it('제목이나 절이 없는 본문도 읽는다', () => {
    expect(parseBody('')).toEqual({ meta: null, sections: [] })
    expect(parseBody('# 제목만').sections).toEqual([])
  })

  it('반려 뒤 해결이 다시 쓰이면 절을 합치고 확인은 마지막 것을 쓴다', () => {
    const reworked = ['## 문제', '- 문제', '## 해결', '- 옛 해결', '- 확인: 옛 확인', '## 반려', '사유', '## 해결', '- 새 해결', '- 확인: 새 확인'].join('\n')
    const merged = mergeSameTitle(parseBody(reworked).sections)
    const solution = merged.find((section) => section.title === '해결')
    const split = splitSolution(solution?.blocks ?? [])

    expect(merged.map((section) => section.title)).toEqual(['문제', '해결', '반려'])
    expect(split.confirmation).toBe('새 확인')
    expect(JSON.stringify(split.blocks)).toContain('새 해결')
    expect(JSON.stringify(split.blocks)).toContain('옛 해결')
  })
})
