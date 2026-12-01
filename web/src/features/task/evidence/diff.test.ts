import { parseDiff, skipMarkerLines, summarizeFiles, verificationRows } from './diff'

const text = [
  'diff --git a/A.kt b/A.kt',
  '--- a/A.kt',
  '+++ b/A.kt',
  '@@ -40,6 +40,7 @@ class A(',
  '     @Test',
  '+    @Disabled("나중에")',
  '     fun x() {',
  '-        old()',
  '+        new()',
].join('\n')

describe('diff 읽기', () => {
  it('머리 줄은 빼고 hunk·추가·삭제·그대로 줄로 나누고 줄 번호를 센다', () => {
    const lines = parseDiff(text)

    expect(lines.map((line) => line.kind)).toEqual(['hunk', 'context', 'add', 'context', 'delete', 'add'])
    expect(lines[2]).toMatchObject({ kind: 'add', text: '    @Disabled("나중에")', newNumber: 41 })
    expect(lines[4]).toMatchObject({ kind: 'delete', oldNumber: 42 })
  })

  it('추가된 줄 가운데 건너뛰기 표식이 있는 줄만 찾는다', () => {
    const marked = skipMarkerLines(parseDiff(text))

    expect(marked.map((line) => line.newNumber)).toEqual([41])
  })

  it.each(['+  it.skip("a", () => {})', '+  xit("a")', '+  xdescribe("a")', '+@Ignore', '+  test.skip("a")'])('%s 를 건너뛰기 표식으로 본다', (line) => {
    expect(skipMarkerLines(parseDiff(`@@ -1 +1 @@\n${line}`))).toHaveLength(1)
  })

  it('지워진 표식이나 그대로 있는 표식은 경고하지 않는다', () => {
    expect(skipMarkerLines(parseDiff('@@ -1,2 +1,2 @@\n-@Disabled\n @Disabled'))).toHaveLength(0)
  })
})

describe('변경 파일 요약', () => {
  it('추가·삭제 합계와 파일 수를 센다', () => {
    const summary = summarizeFiles([
      { path: 'a', added: 41, deleted: 2, binary: false },
      { path: 'b', added: 58, deleted: 0, binary: false },
      { path: 'c.png', added: null, deleted: null, binary: true },
    ])

    expect(summary).toEqual({ added: 99, deleted: 2, count: 3 })
  })
})

describe('검증 기록 줄', () => {
  const record = (id: string, testCount: number | null, grade = 'verified') => ({
    id,
    kind: 'full',
    grade,
    treeHash: '3f9a1c2d0000',
    exitCode: 0,
    testCount,
    startedAt: 1000,
    finishedAt: 73_000,
  })

  it('소요 시간과 이전 기록 대비 테스트 수 변화를 계산한다', () => {
    const rows = verificationRows([record('v2', 18), record('v1', 12)])

    expect(rows[0]).toMatchObject({ duration: '1분 12초', testDelta: '+6', tree: '3f9a1c2' })
    expect(rows[1]?.testDelta).toBeNull()
  })

  it('끝나지 않은 검증은 소요 시간이 없다', () => {
    const rows = verificationRows([{ ...record('v1', null), finishedAt: null }])

    expect(rows[0]?.duration).toBeNull()
  })
})
