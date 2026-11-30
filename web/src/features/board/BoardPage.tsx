import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { isApiError } from '../../api/client'
import { describeError } from '../../api/errors'
import { useBoard } from '../../api/queries'
import { useNow } from '../sessions/useNow'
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

export function BoardPage() {
  const { projectId = '' } = useParams()
  const now = useNow(CLOCK_TICK_MS)
  const board = useBoard(projectId)

  if (board.isError) {
    const notFound = isApiError(board.error) && board.error.status === 404
    return (
      <section>
        <h1 className={styles.title}>업무</h1>
        <p className={styles.notice} role="alert">
          {notFound ? '이 프로젝트를 찾을 수 없어요.' : describeError(board.error)}
        </p>
      </section>
    )
  }

  const { tasks, error } = readBoard(board.data)
  const columns = groupColumns(tasks)
  const loading = board.isPending
  return (
    <section aria-busy={loading}>
      <header className={styles.header}>
        <div>
          <h1 className={styles.title}>업무</h1>
          <p className={styles.summary}>{loading ? '불러오는 중이에요.' : progressSummary(tasks)}</p>
        </div>
        <div className={styles.toggle} role="group" aria-label="보기 전환">
          <span className={styles.toggleActive} aria-current="page">
            보드
          </span>
          <Link to={`/projects/${encodeURIComponent(projectId)}/history`} className={styles.toggleLink}>
            기록
          </Link>
        </div>
      </header>
      {error === null ? null : (
        <p className={styles.notice} role="alert">
          {error}
        </p>
      )}
      {loading ? null : error === null && tasks.length === 0 ? (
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
