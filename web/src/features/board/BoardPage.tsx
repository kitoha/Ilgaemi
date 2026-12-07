import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { isApiError } from '../../api/client'
import { describeError } from '../../api/errors'
import { useBoard } from '../../api/queries'
import { ErrorState } from '../../ui/ErrorState'
import { NewTaskButton } from '../newTask/NewTaskButton'
import { useNow } from '../sessions/useNow'
import { CopyButton } from '../setup/CopyButton'
import { documentProblems, readInvalidDocuments, type DocumentProblem } from './documentProblems'
import { groupColumns, progressSummary, readBoard, visiblePerColumn, type Column } from './columns'
import { TaskCard } from './TaskCard'
import styles from './BoardPage.module.css'

const CLOCK_TICK_MS = 60_000

function BoardColumn({ column, now }: { column: Column; now: Date }) {
  const [expanded, setExpanded] = useState(false)
  const shown = expanded ? column.tasks : column.tasks.slice(0, visiblePerColumn)
  const hidden = column.tasks.length - shown.length
  return (
    <section className={styles.column} aria-labelledby={`column-${column.definition.id}`}>
      <h2 id={`column-${column.definition.id}`} className={styles.columnTitle}>
        {column.definition.title}
        <span className={styles.columnCount}>{column.tasks.length}</span>
      </h2>
      <ul className={styles.cards}>
        {shown.map((task) => (
          <TaskCard key={task.id} task={task} now={now} />
        ))}
      </ul>
      {hidden > 0 ? (
        <button type="button" className={styles.more} onClick={() => setExpanded(true)}>
          {hidden}개 더 보기
        </button>
      ) : null}
    </section>
  )
}

function DocumentProblemCard({ problem }: { problem: DocumentProblem }) {
  const copyLabel = problem.paths.length > 1 ? '두 문서 경로 복사' : '문서 경로 복사'
  return (
    <li className={styles.card}>
      <span className={styles.badge} data-tone="blocked">
        <span className={styles.dot} aria-hidden="true" />
        문서 오류
      </span>
      {problem.taskId === null ? null : <span className={styles.cardId}>{problem.taskId}</span>}
      <h3 className={styles.cardTitle}>{problem.title}</h3>
      <p className={styles.reason}>{problem.message}</p>
      <ul className={styles.paths}>
        {problem.paths.map((path) => (
          <li key={path}>
            <code>{path}</code>
          </li>
        ))}
      </ul>
      <CopyButton text={problem.paths.join('\n')} label={copyLabel} />
    </li>
  )
}

function DocumentProblems({ problems }: { problems: DocumentProblem[] }) {
  if (problems.length === 0) {
    return null
  }
  return (
    <section className={styles.problems} aria-labelledby="document-problems-title">
      <h2 id="document-problems-title" className={styles.columnTitle}>
        문서 오류
        <span className={styles.columnCount}>{problems.length}</span>
      </h2>
      <p className={styles.problemsHint}>마지막 정상 상태는 그대로 지켜요. 문서를 고치면 저절로 사라져요.</p>
      <ul className={styles.problemCards}>
        {problems.map((problem) => (
          <DocumentProblemCard key={problem.key} problem={problem} />
        ))}
      </ul>
    </section>
  )
}

export function BoardPage() {
  const { projectId = '' } = useParams()
  const now = useNow(CLOCK_TICK_MS)
  const board = useBoard(projectId)

  if (board.isError) {
    const notFound = isApiError(board.error) && board.error.status === 404
    return (
      <section>
        <h1 className={styles.title}>업무</h1>
        {notFound ? (
          <ErrorState title="이 프로젝트를 찾을 수 없어요" message="등록된 프로젝트인지 설정 파일을 확인해 주세요.">
            <Link to="/">오늘 볼 것으로 돌아가기</Link>
          </ErrorState>
        ) : (
          <ErrorState title="업무를 불러오지 못했어요" message={describeError(board.error)} onRetry={() => void board.refetch()} />
        )}
      </section>
    )
  }

  const { tasks, error } = readBoard(board.data)
  const columns = groupColumns(tasks)
  const problems = documentProblems(tasks, readInvalidDocuments(board.data))
  const loading = board.isPending
  return (
    <section aria-busy={loading}>
      <header className={styles.header}>
        <div>
          <h1 className={styles.title}>업무</h1>
          <p className={styles.summary}>{loading ? '불러오는 중이에요.' : progressSummary(tasks)}</p>
        </div>
        <div className={styles.headerActions}>
          <div className={styles.toggle} role="group" aria-label="보기 전환">
            <span className={styles.toggleActive} aria-current="page">
              보드
            </span>
            <Link to={`/projects/${encodeURIComponent(projectId)}/history`} className={styles.toggleLink}>
              기록
            </Link>
          </div>
          <NewTaskButton projectId={projectId} />
        </div>
      </header>
      {error === null ? null : (
        <p className={styles.notice} role="alert">
          {error}
        </p>
      )}
      {loading ? null : <DocumentProblems problems={problems} />}
      {loading ? null : error === null && tasks.length === 0 && problems.length === 0 ? (
        <div className={styles.empty}>
          <p className={styles.emptyTitle}>아직 업무가 없어요</p>
          <p className={styles.emptyText}>볼트에 업무 문서를 추가하면 여기에 나타나요.</p>
        </div>
      ) : (
        <div className={styles.columns}>
          {columns.map((column) => (
            <BoardColumn key={column.definition.id} column={column} now={now} />
          ))}
        </div>
      )}
    </section>
  )
}
