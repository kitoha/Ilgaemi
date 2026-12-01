import type { ReactNode } from 'react'
import styles from './ErrorState.module.css'

interface ErrorStateProps {
  title: string
  message: string
  onRetry?: () => void
  children?: ReactNode
}

export function ErrorState({ title, message, onRetry, children }: ErrorStateProps) {
  return (
    <div className={styles.state} role="alert">
      <p className={styles.title}>{title}</p>
      <p className={styles.message}>{message}</p>
      {onRetry === undefined && children === undefined ? null : (
        <div className={styles.actions}>
          {onRetry === undefined ? null : (
            <button type="button" className={styles.retry} onClick={onRetry}>
              다시 불러오기
            </button>
          )}
          {children}
        </div>
      )}
    </div>
  )
}
