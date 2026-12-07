import type { ReactNode } from 'react'
import { stepNumbers, stepTitles, type StepId, type StepStatus } from './steps'
import styles from './SetupPage.module.css'

function Marker({ number, status }: { number: number; status: StepStatus }) {
  return (
    <span className={styles.marker} data-status={status} aria-hidden="true">
      {status === 'done' ? (
        <svg width="14" height="14" viewBox="0 0 14 14" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
          <path d="M3 7.4 5.8 10 11 4.4" />
        </svg>
      ) : (
        number
      )}
    </span>
  )
}

export interface StepCardProps {
  id: StepId
  status: StepStatus
  expanded: boolean
  summary?: ReactNode
  onChange?: () => void
  onCancel?: () => void
  children: ReactNode
}

export function StepCard({ id, status, expanded, summary, onChange, onCancel, children }: StepCardProps) {
  const title = stepTitles[id]
  return (
    <li className={styles.step} data-status={expanded ? 'current' : status} aria-current={status === 'current' ? 'step' : undefined}>
      <Marker number={stepNumbers[id]} status={status} />
      <div className={styles.stepBody}>
        <div className={styles.stepHead}>
          <h2 className={styles.stepTitle}>{title}</h2>
          {status === 'done' && !expanded ? <span className={styles.badgeDone}>완료</span> : null}
          {status === 'current' && expanded ? <span className={styles.badgeCurrent}>지금 할 일</span> : null}
          {!expanded && onChange !== undefined ? (
            <button type="button" className={`${styles.button} ${styles.stepAction}`} aria-label={`${title} 바꾸기`} onClick={onChange}>
              바꾸기
            </button>
          ) : null}
          {expanded && onCancel !== undefined ? (
            <button type="button" className={`${styles.button} ${styles.stepAction}`} aria-label={`${title} 그만 바꾸기`} onClick={onCancel}>
              닫기
            </button>
          ) : null}
        </div>
        {expanded ? children : summary === undefined ? null : <div className={styles.summary}>{summary}</div>}
      </div>
    </li>
  )
}
