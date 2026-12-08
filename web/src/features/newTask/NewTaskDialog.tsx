import { useEffect, useId, useRef, useState, type FormEvent } from 'react'
import { useBoard } from '../../api/queries'
import { withObjectParticle } from '../../ui/particle'
import { pendingDeps, readBoard } from '../board/columns'
import { StartButton } from '../start/StartButton'
import { creationFailure, useCreateTask } from './createTask'
import styles from './NewTask.module.css'

interface NewTaskDialogProps {
  projectIds: string[]
  initialProjectId: string
  onClose: () => void
  initialTask?: { title: string; description: string }
  onCreated?: (taskId: string) => void
}

function useCloseOnEscape(onClose: () => void) {
  useEffect(() => {
    function onKey(event: KeyboardEvent) {
      if (event.key === 'Escape' && !event.isComposing) {
        onClose()
      }
    }
    window.addEventListener('keydown', onKey)
    return () => {
      window.removeEventListener('keydown', onKey)
    }
  }, [onClose])
}

export function NewTaskDialog({ projectIds, initialProjectId, onClose, initialTask, onCreated }: NewTaskDialogProps) {
  const id = useId()
  const create = useCreateTask()
  const [projectId, setProjectId] = useState(initialProjectId)
  const [title, setTitle] = useState(initialTask?.title ?? '')
  const [description, setDescription] = useState(initialTask?.description ?? '')
  const [role, setRole] = useState('')
  const [deps, setDeps] = useState<string[]>([])
  const titleRef = useRef<HTMLInputElement>(null)

  const { tasks } = readBoard(useBoard(projectId).data)
  const roles = [...new Set(tasks.flatMap((task) => (task.role ? [task.role] : [])))].sort()
  const candidates = tasks.filter((task) => task.state !== '완료' && !deps.includes(task.id))

  useEffect(() => {
    titleRef.current?.focus()
  }, [])
  useCloseOnEscape(onClose)

  const canSubmit = title.trim() !== '' && !create.isPending

  function submit(event: FormEvent) {
    event.preventDefault()
    if (!canSubmit) {
      return
    }
    create.mutate(
      {
        projectId,
        task: {
          title: title.trim(),
          ...(description.trim() === '' ? {} : { description: description.trim() }),
          ...(role.trim() === '' ? {} : { role: role.trim() }),
          deps,
        },
      },
      { onSuccess: (detail) => onCreated?.(detail.task.id) },
    )
  }

  function changeProject(next: string) {
    setProjectId(next)
    setDeps([])
  }

  const created = create.data?.task
  return (
    <div className={styles.backdrop}>
      <div className={styles.dialog} role="dialog" aria-modal="true" aria-labelledby={`${id}-heading`}>
        <div className={styles.head}>
          <h2 id={`${id}-heading`} className={styles.heading}>
            새 업무
          </h2>
          {projectIds.length > 1 && created === undefined ? (
            <label className={styles.projectField}>
              프로젝트
              <select className={styles.input} value={projectId} onChange={(event) => changeProject(event.target.value)}>
                {projectIds.map((candidate) => (
                  <option key={candidate} value={candidate}>
                    {candidate}
                  </option>
                ))}
              </select>
            </label>
          ) : null}
        </div>

        {created !== undefined ? (
          <div className={styles.result}>
            <p className={styles.resultText}>{withObjectParticle(created.id)} 만들었어요.</p>
            <StartButton projectId={created.projectId} taskId={created.id} waitingOn={pendingDeps(created).map((dep) => dep.id)} />
            <div className={styles.actions}>
              <button type="button" className={styles.secondary} onClick={onClose} autoFocus>
                닫기
              </button>
            </div>
          </div>
        ) : (
          <form onSubmit={submit}>
            <label className={styles.label} htmlFor={`${id}-title`}>
              무엇을 할까요?
            </label>
            <input
              id={`${id}-title`}
              ref={titleRef}
              className={styles.input}
              value={title}
              maxLength={200}
              autoComplete="off"
              onChange={(event) => setTitle(event.target.value)}
            />
            <details className={styles.more} open={initialTask !== undefined}>
              <summary className={styles.moreSummary}>더 적기 (선택)</summary>
              <label className={styles.label} htmlFor={`${id}-description`}>
                설명
              </label>
              <textarea
                id={`${id}-description`}
                className={styles.input}
                rows={3}
                value={description}
                onChange={(event) => setDescription(event.target.value)}
              />
              <label className={styles.label} htmlFor={`${id}-role`}>
                역할
              </label>
              <input
                id={`${id}-role`}
                className={styles.input}
                list={`${id}-roles`}
                value={role}
                maxLength={40}
                autoComplete="off"
                onChange={(event) => setRole(event.target.value)}
              />
              <datalist id={`${id}-roles`}>
                {roles.map((candidate) => (
                  <option key={candidate} value={candidate} />
                ))}
              </datalist>
              <label className={styles.label} htmlFor={`${id}-deps`}>
                먼저 끝낼 업무
              </label>
              {deps.length === 0 ? null : (
                <ul className={styles.chips}>
                  {deps.map((dep) => (
                    <li key={dep} className={styles.chip}>
                      {dep}
                      <button
                        type="button"
                        className={styles.chipRemove}
                        aria-label={`${dep} 빼기`}
                        onClick={() => setDeps(deps.filter((other) => other !== dep))}
                      >
                        ✕
                      </button>
                    </li>
                  ))}
                </ul>
              )}
              <select
                id={`${id}-deps`}
                className={styles.input}
                value=""
                onChange={(event) => setDeps([...deps, event.target.value])}
              >
                <option value="" disabled>
                  {candidates.length === 0 ? '고를 업무가 없어요' : '업무 고르기'}
                </option>
                {candidates.map((task) => (
                  <option key={task.id} value={task.id}>
                    {task.id} {task.title}
                  </option>
                ))}
              </select>
            </details>
            <p className={styles.hint}>완료 기준이 없으면 개미가 제안하고 물어봐요.</p>
            {create.isError ? (
              <p className={styles.error} role="alert">
                {creationFailure(create.error)}
              </p>
            ) : null}
            <div className={styles.actions}>
              <button type="button" className={styles.secondary} onClick={onClose}>
                취소
              </button>
              <button type="submit" className={styles.primary} disabled={!canSubmit}>
                만들기
              </button>
            </div>
          </form>
        )}
      </div>
    </div>
  )
}
