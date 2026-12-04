import { useEffect, useId, useRef, type ReactNode } from 'react'
import { Link } from 'react-router'
import { withCopula } from '../../ui/particle'
import { taskPath } from '../home/inbox'
import { creationFailure } from '../newTask/createTask'
import { StartButton } from '../start/StartButton'
import { parseBody } from '../task/body'
import { Blocks } from '../task/Rich'
import { dailyMessage, type DailySummary, type DirectionCheck } from './wrapUp'
import styles from './WrapUp.module.css'

interface WrapUpDialogProps {
  title: string
  projectName: string | null
  error: unknown
  pending: boolean
  onRetry: () => void
  onClose: () => void
  children: ReactNode
}

export function WrapUpDialog({ title, projectName, error, pending, onRetry, onClose, children }: WrapUpDialogProps) {
  const titleId = useId()
  const closeRef = useRef<HTMLButtonElement>(null)

  useEffect(() => {
    closeRef.current?.focus()
  }, [])

  useEffect(() => {
    function onKey(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        onClose()
      }
    }
    window.addEventListener('keydown', onKey)
    return () => {
      window.removeEventListener('keydown', onKey)
    }
  }, [onClose])

  return (
    <div className={styles.backdrop}>
      <div className={styles.dialog} role="dialog" aria-modal="true" aria-labelledby={titleId}>
        <h2 id={titleId} className={styles.title}>
          {title}
        </h2>
        {projectName === null ? null : <p className={styles.project}>{projectName}</p>}
        <div aria-live="polite">
          {pending ? <p className={styles.note}>불러오는 중이에요.</p> : null}
          {error === null ? null : (
            <p className={styles.error} role="alert">
              {creationFailure(error)}
            </p>
          )}
          {children}
        </div>
        <div className={styles.actions}>
          {error === null ? null : (
            <button type="button" className={styles.button} onClick={onRetry}>
              다시 시도
            </button>
          )}
          <button type="button" ref={closeRef} className={styles.button} onClick={onClose}>
            닫기
          </button>
        </div>
      </div>
    </div>
  )
}

export function DailySummaryResult({ summary }: { summary: DailySummary }) {
  const sections = parseBody(summary.content).sections.filter((section) => section.blocks.length > 0)
  return (
    <>
      <p className={styles.message}>{dailyMessage(summary.result)}</p>
      <p className={styles.path}>{summary.path}</p>
      <div className={styles.content}>
        {sections.map((section, index) => (
          <section key={index}>
            <h3 className={styles.sectionTitle}>{section.title}</h3>
            <Blocks blocks={section.blocks} />
          </section>
        ))}
      </div>
    </>
  )
}

export function DirectionCheckResult({ check }: { check: DirectionCheck }) {
  return (
    <div className={styles.result}>
      <p className={styles.message}>{check.created ? '방향 점검 업무를 만들었어요.' : `오늘 방향 점검은 ${withCopula(check.taskId)}.`}</p>
      <Link to={taskPath({ projectId: check.projectId, id: check.taskId })} className={styles.taskLink}>
        <span className={styles.taskId}>{check.taskId}</span> {check.title}
      </Link>
      <StartButton projectId={check.projectId} taskId={check.taskId} waitingOn={[]} />
    </div>
  )
}
