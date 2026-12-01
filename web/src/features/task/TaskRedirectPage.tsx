import { useQuery } from '@tanstack/react-query'
import { Navigate, useParams } from 'react-router'
import { describeError } from '../../api/errors'
import { queryOptions } from '../../api/queries'
import { taskPath } from '../home/inbox'
import styles from './TaskDetailPage.module.css'

export function TaskRedirectPage() {
  const { taskId = '' } = useParams()
  const task = useQuery(queryOptions.task(taskId))
  if (task.data !== undefined) {
    return <Navigate to={taskPath(task.data.task)} replace />
  }
  if (task.isError) {
    return (
      <section>
        <h1 className={styles.notFoundTitle}>{taskId}</h1>
        <p className={styles.error} role="alert">
          {describeError(task.error)}
        </p>
      </section>
    )
  }
  return (
    <section aria-busy="true">
      <h1 className={styles.notFoundTitle}>{taskId}</h1>
      <p className={styles.recordEmpty}>불러오는 중이에요.</p>
    </section>
  )
}
