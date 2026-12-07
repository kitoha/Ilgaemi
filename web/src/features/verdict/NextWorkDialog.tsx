import { useEffect, useState } from 'react'
import { NewTaskDialog } from '../newTask/NewTaskDialog'
import type { NextTaskDraft } from './verdict'
import styles from './Verdict.module.css'

interface NextWorkDialogProps {
  projectId: string
  drafts: NextTaskDraft[]
  onCreated: (taskId: string) => void
  onClose: () => void
}

function DraftPicker({ drafts, onPick, onClose }: { drafts: NextTaskDraft[]; onPick: (draft: NextTaskDraft) => void; onClose: () => void }) {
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
      <div className={styles.dialog} role="dialog" aria-modal="true" aria-labelledby="next-work-title">
        <h2 id="next-work-title" className={styles.dialogTitle}>
          어떤 일을 이어서 할까요?
        </h2>
        <ul className={styles.drafts}>
          {drafts.map((draft, index) => (
            <li key={index}>
              <button type="button" className={styles.draft} autoFocus={index === 0} onClick={() => onPick(draft)}>
                {draft.text}
              </button>
            </li>
          ))}
        </ul>
        <div className={styles.dialogActions}>
          <button type="button" className={styles.secondary} onClick={onClose}>
            취소
          </button>
        </div>
      </div>
    </div>
  )
}

export function NextWorkDialog({ projectId, drafts, onCreated, onClose }: NextWorkDialogProps) {
  const [options] = useState(drafts)
  const [picked, setPicked] = useState<NextTaskDraft | undefined>(options.length === 1 ? options[0] : undefined)
  if (options.length > 1 && picked === undefined) {
    return <DraftPicker drafts={options} onPick={setPicked} onClose={onClose} />
  }
  return (
    <NewTaskDialog
      projectIds={[projectId]}
      initialProjectId={projectId}
      {...(picked === undefined ? {} : { initialTask: { title: picked.title, description: picked.description } })}
      onCreated={onCreated}
      onClose={onClose}
    />
  )
}
