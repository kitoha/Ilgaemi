import { useEffect, useRef, useState } from 'react'
import { describeError } from '../../api/errors'
import { rejectCategories, useSendBack, type SendBack } from './actions'
import styles from './BoardPage.module.css'

interface RejectDialogProps {
  projectId: string
  taskId: string
  title: string
  onClose: () => void
  wording?: DialogWording
  action?: SendBack
  onDone?: () => void
}

interface DialogWording {
  heading: string
  field: string
  hint: string
  submit: string
}

export function RejectDialog({ projectId, taskId, title, onClose, wording, action = 'reject', onDone }: RejectDialogProps) {
  const reject = useSendBack(action)
  const words = wording ?? {
    heading: '반려',
    field: '반려 사유',
    hint: '반려하면 할 일로 돌아가고, 사유는 업무 문서의 판정 항목에 날짜와 함께 남아요.',
    submit: '반려',
  }
  const [category, setCategory] = useState<string | null>(null)
  const [reason, setReason] = useState('')
  const reasonRef = useRef<HTMLTextAreaElement>(null)

  useEffect(() => {
    reasonRef.current?.focus()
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

  const canSubmit = reason.trim() !== '' && !reject.isPending

  function submit() {
    reject.mutate(
      { target: { projectId, taskId }, input: { category, reason: reason.trim() } },
      {
        onSuccess: () => {
          onDone?.()
          onClose()
        },
      },
    )
  }

  return (
    <div className={styles.backdrop}>
      <div className={styles.dialog} role="dialog" aria-modal="true" aria-labelledby="reject-title">
        <h2 id="reject-title" className={styles.dialogTitle}>
          {taskId} {words.heading}
        </h2>
        <p className={styles.dialogText}>{title}</p>
        <div className={styles.chips} role="group" aria-label="자주 쓰는 사유">
          {rejectCategories.map((item) => (
            <button
              key={item.code}
              type="button"
              className={styles.chip}
              aria-pressed={category === item.code}
              onClick={() => {
                setCategory(category === item.code ? null : item.code)
              }}
            >
              {item.label}
            </button>
          ))}
        </div>
        <label className={styles.fieldLabel} htmlFor="reject-reason">
          {words.field}
        </label>
        <textarea
          id="reject-reason"
          ref={reasonRef}
          className={styles.textarea}
          value={reason}
          rows={4}
          onChange={(event) => {
            setReason(event.target.value)
          }}
        />
        <p className={styles.dialogHint}>{words.hint}</p>
        {reject.isError ? (
          <p className={styles.cardError} role="alert">
            {describeError(reject.error)}
          </p>
        ) : null}
        <div className={styles.dialogActions}>
          <button type="button" className={styles.secondary} onClick={onClose}>
            취소
          </button>
          <button type="button" className={styles.danger} disabled={!canSubmit} onClick={submit}>
            {words.submit}
          </button>
        </div>
      </div>
    </div>
  )
}
