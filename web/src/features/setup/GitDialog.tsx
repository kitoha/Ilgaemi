import { useEffect, useRef } from 'react'
import type { GitProblem } from '../../api/queries'
import { CopyButton } from './CopyButton'
import styles from './SetupPage.module.css'

const notARepository = '/problems/not-a-git-repository'

interface GitDialogProps {
  problem: GitProblem
  checking: boolean
  onRecheck: () => void
  onClose: () => void
}

export function GitDialog({ problem, checking, onRecheck, onClose }: GitDialogProps) {
  const recheckRef = useRef<HTMLButtonElement>(null)

  useEffect(() => {
    recheckRef.current?.focus()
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
      <div className={styles.dialog} role="dialog" aria-modal="true" aria-labelledby="git-dialog-title">
        <h2 id="git-dialog-title" className={styles.dialogTitle}>
          {problem.type === notARepository ? 'git 저장소가 아니에요' : '이 폴더는 등록할 수 없어요'}
        </h2>
        <p className={styles.text}>{problem.message}</p>
        {problem.command ? (
          <div className={styles.command}>
            <code>{problem.command}</code>
            <CopyButton text={problem.command} label="복사" />
          </div>
        ) : null}
        <div className={styles.dialogActions}>
          <button type="button" className={styles.button} onClick={onClose}>
            닫기
          </button>
          <button ref={recheckRef} type="button" className={styles.primary} disabled={checking} onClick={onRecheck}>
            다시 확인
          </button>
        </div>
      </div>
    </div>
  )
}
