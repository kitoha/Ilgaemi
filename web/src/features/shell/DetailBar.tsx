import { Link, useLocation } from 'react-router'
import { ChevronLeftIcon } from './icons'
import { readOrigin, type DetailOrigin } from './origin'
import styles from './DetailBar.module.css'

interface DetailBarProps {
  taskId: string
  projectId: string
}

export function DetailBar({ taskId, projectId }: DetailBarProps) {
  const location = useLocation()
  const boardPath = `/projects/${encodeURIComponent(projectId)}/board`
  const back: DetailOrigin = readOrigin(location.state) ?? { label: '업무', to: boardPath }
  return (
    <div className={styles.bar}>
      <Link to={back.to} className={styles.back}>
        <ChevronLeftIcon />
        {back.label}
      </Link>
      <nav aria-label="브레드크럼">
        <ol className={styles.crumbs}>
          <li>
            <Link to={boardPath} className={styles.crumbLink}>
              업무
            </Link>
          </li>
          <li className={styles.separator} aria-hidden="true">
            /
          </li>
          <li className={styles.current} aria-current="page">
            {taskId}
          </li>
        </ol>
      </nav>
    </div>
  )
}
