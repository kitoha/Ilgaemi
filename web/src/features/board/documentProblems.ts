import type { BoardTask } from './columns'

export interface InvalidDocument {
  docPath: string
  reason: string
}

export interface DocumentProblem {
  key: string
  taskId: string | null
  title: string
  message: string
  paths: string[]
}

const unknownState = /^state '(.*)'는 알 수 없는 상태예요\. (.*) 중 하나로 고쳐 주세요$/
const duplicateId = /^id (.+)가 (.+) 와 겹쳐요$/

export function fileName(path: string): string {
  return path.slice(path.lastIndexOf('/') + 1)
}

function describeUnknownState(raw: string): string {
  const match = unknownState.exec(raw)
  if (match === null) {
    return raw
  }
  const [, value, allowed] = match
  return `없는 state 값이에요: "${value}". ${(allowed ?? '').split(' | ').join(', ')} 중 하나로 고쳐 주세요.`
}

export function readInvalidDocuments(data: unknown): InvalidDocument[] {
  const list = (data as { invalidDocuments?: unknown } | null | undefined)?.invalidDocuments
  if (!Array.isArray(list)) {
    return []
  }
  return list.filter(
    (entry): entry is InvalidDocument =>
      typeof entry === 'object' && entry !== null && typeof (entry as InvalidDocument).docPath === 'string' && typeof (entry as InvalidDocument).reason === 'string',
  )
}

export function documentProblems(tasks: readonly BoardTask[], invalid: readonly InvalidDocument[]): DocumentProblem[] {
  const fromTasks = tasks
    .filter((task) => task.documentError)
    .map<DocumentProblem>((task) => ({
      key: `task:${task.id}:${task.docPath}`,
      taskId: task.id,
      title: task.title,
      message: describeUnknownState(task.documentError ?? ''),
      paths: [task.docPath],
    }))
  const fromDocuments = invalid.map<DocumentProblem>((document) => {
    const duplicate = duplicateId.exec(document.reason)
    if (duplicate !== null) {
      const [, id = '', firstPath = ''] = duplicate
      return {
        key: `doc:${document.docPath}`,
        taskId: id,
        title: tasks.find((task) => task.id === id)?.title ?? fileName(document.docPath),
        message: `같은 ID가 두 문서에 있어요. ${fileName(firstPath)}, ${fileName(document.docPath)} 중 하나의 ID를 바꿔 주세요.`,
        paths: [firstPath, document.docPath],
      }
    }
    return {
      key: `doc:${document.docPath}`,
      taskId: null,
      title: fileName(document.docPath),
      message: document.reason === '' ? '문서를 읽지 못했어요. 문서를 열어 머리글(frontmatter)을 확인해 주세요.' : document.reason,
      paths: [document.docPath],
    }
  })
  return [...fromTasks, ...fromDocuments]
}
