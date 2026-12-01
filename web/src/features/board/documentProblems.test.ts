import type { BoardTask } from './columns'
import { documentProblems, readInvalidDocuments } from './documentProblems'

function task(overrides: Partial<BoardTask>): BoardTask {
  return { id: 'T01', projectId: 'p', title: '제목', state: '할 일', role: '백엔드', docPath: '업무/T01-제목.md', deps: [], ...overrides }
}

describe('문서 오류', () => {
  it('없는 state 값은 값과 쓸 수 있는 값을 풀어 쓰고 문서 위치를 준다', () => {
    const problems = documentProblems(
      [
        task({
          id: 'T19',
          title: '볼트 감시와 재스캔',
          state: '완료됨',
          docPath: '업무/T19-볼트.md',
          documentError: "state '완료됨'는 알 수 없는 상태예요. 할 일 | 질문 있음 | 완료 중 하나로 고쳐 주세요",
        }),
        task({ id: 'T02' }),
      ],
      [],
    )

    expect(problems).toEqual([
      {
        key: 'task:T19:업무/T19-볼트.md',
        taskId: 'T19',
        title: '볼트 감시와 재스캔',
        message: '없는 state 값이에요: "완료됨". 할 일, 질문 있음, 완료 중 하나로 고쳐 주세요.',
        paths: ['업무/T19-볼트.md'],
      },
    ])
  })

  it('중복 ID는 두 문서 이름과 고칠 방법을 말하고 두 경로를 준다', () => {
    const problems = documentProblems(
      [task({ id: 'T09', title: 'hooks 수신', docPath: '업무/T09-훅-수신.md' })],
      [{ docPath: '업무/T09-훅-수신 2.md', reason: 'id T09가 업무/T09-훅-수신.md 와 겹쳐요' }],
    )

    expect(problems).toEqual([
      {
        key: 'doc:업무/T09-훅-수신 2.md',
        taskId: 'T09',
        title: 'hooks 수신',
        message: '같은 ID가 두 문서에 있어요. T09-훅-수신.md, T09-훅-수신 2.md 중 하나의 ID를 바꿔 주세요.',
        paths: ['업무/T09-훅-수신.md', '업무/T09-훅-수신 2.md'],
      },
    ])
  })

  it('읽지 못한 문서는 파일 이름과 서버가 준 이유를 보인다', () => {
    const problems = documentProblems([], [{ docPath: '업무/T50-깨짐.md', reason: '머리글이 닫히지 않았어요' }, { docPath: '업무/T51.md', reason: '' }])

    expect(problems.map((problem) => [problem.title, problem.message])).toEqual([
      ['T50-깨짐.md', '머리글이 닫히지 않았어요'],
      ['T51.md', '문서를 읽지 못했어요. 문서를 열어 머리글(frontmatter)을 확인해 주세요.'],
    ])
  })

  it('응답 모양이 틀리면 빈 목록으로 읽는다', () => {
    expect(readInvalidDocuments(undefined)).toEqual([])
    expect(readInvalidDocuments({ invalidDocuments: [{ docPath: 'a' }, { docPath: 'b', reason: 'c' }] })).toEqual([{ docPath: 'b', reason: 'c' }])
  })
})
