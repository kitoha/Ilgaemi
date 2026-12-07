import { useCallback, useState } from 'react'
import { useProjects } from '../../api/queries'
import { readProjects } from '../home/inbox'
import { readLastProjectId } from '../shell/lastProject'
import { NewTaskDialog } from './NewTaskDialog'
import styles from './NewTask.module.css'

export function NewTaskButton({ projectId }: { projectId?: string }) {
  const [open, setOpen] = useState(false)
  const projectIds = readProjects(useProjects().data).map((project) => project.id)
  const close = useCallback(() => setOpen(false), [])

  const initialProjectId = [projectId, readLastProjectId(), projectIds[0]].find(
    (candidate): candidate is string => typeof candidate === 'string' && projectIds.includes(candidate),
  )
  if (initialProjectId === undefined) {
    return null
  }
  return (
    <>
      <button type="button" className={styles.secondary} onClick={() => setOpen(true)}>
        + 새 업무
      </button>
      {open ? <NewTaskDialog projectIds={projectIds} initialProjectId={initialProjectId} onClose={close} /> : null}
    </>
  )
}
