import { useQuery } from '@tanstack/react-query'
import { useId, useState, type ReactNode } from 'react'
import { Link } from 'react-router'
import { describeError } from '../../api/errors'
import { queryOptions } from '../../api/queries'
import { mostSpecificStatus, type Tone } from '../../ui/taskStatus'
import { useAnswer } from '../board/actions'
import type { TaskDetail } from '../board/columns'
import { originState } from '../shell/origin'
import { gradeBadge, reasonLine, taskPath, waitingLabel, type InboxTask } from './inbox'
import styles from './HomePage.module.css'

function Badge({ tone, children }: { tone: Tone; children: string }) {
  return (
    <span className={styles.badge} data-tone={tone}>
      <span className={styles.dot} aria-hidden="true" />
      {children}
    </span>
  )
}

interface RowFrameProps {
  task: InboxTask
  now: Date
  children: ReactNode
  action?: ReactNode
}

function RowFrame({ task, now, children, action }: RowFrameProps) {
  const status = mostSpecificStatus(task.state)
  const grade = gradeBadge(task)
  const waiting = waitingLabel(task, now)
  return (
    <li className={styles.row}>
      <span className={styles.stateCell}>
        <Badge tone={status.tone}>{status.label}</Badge>
      </span>
      <div className={styles.main}>
        <span className={styles.headline}>
          <span className={styles.taskId}>{task.id}</span>
          <span className={styles.taskTitle}>{task.title}</span>
          {grade === null ? null : <Badge tone={grade.tone}>{grade.label}</Badge>}
        </span>
        {children}
      </div>
      <span className={styles.side}>
        {waiting === null ? null : <span className={styles.waiting}>{waiting}</span>}
        {action}
      </span>
    </li>
  )
}

function QuestionRow({ task, now, onAnswered }: { task: InboxTask; now: Date; onAnswered: (detail: TaskDetail) => void }) {
  const detail = useQuery(queryOptions.task(task.id, task.projectId))
  const answer = useAnswer()
  const [writing, setWriting] = useState(false)
  const [draft, setDraft] = useState('')
  const inputId = useId()
  const loaded = detail.data !== undefined
  const question = (detail.data as Partial<TaskDetail> | undefined)?.question ?? null
  const options = question?.options ?? []
  const locked = answer.isPending

  function send(text: string) {
    answer.mutateAsync({ target: { projectId: task.projectId, taskId: task.id }, input: text }).then(onAnswered, () => undefined)
  }

  return (
    <RowFrame task={task} now={now}>
      <span className={styles.reason}>{question?.text ?? reasonLine(task)}</span>
      <div className={styles.answers}>
        {options.map((option, index) => (
          <button key={option} type="button" className={styles.action} disabled={locked} onClick={() => send(option)}>
            {index + 1}. {option}
          </button>
        ))}
        {writing || !(loaded || detail.isError) ? null : (
          <button type="button" className={options.length === 0 ? styles.action : styles.textAction} disabled={locked} onClick={() => setWriting(true)}>
            {options.length === 0 ? '답하기' : '직접 답하기'}
          </button>
        )}
      </div>
      {writing ? (
        <div className={styles.writing}>
          <label className={styles.visuallyHidden} htmlFor={inputId}>
            {task.id} 답변
          </label>
          <textarea id={inputId} className={styles.textarea} rows={3} value={draft} autoFocus onChange={(event) => setDraft(event.target.value)} />
          <button type="button" className={styles.primaryAction} disabled={locked || draft.trim() === ''} onClick={() => send(draft.trim())}>
            답변 보내기
          </button>
        </div>
      ) : null}
      {answer.isError ? (
        <p className={styles.rowError} role="alert">
          {describeError(answer.error)}
        </p>
      ) : null}
    </RowFrame>
  )
}

function LinkRow({ task, now, label }: { task: InboxTask; now: Date; label: string }) {
  return (
    <RowFrame
      task={task}
      now={now}
      action={
        <Link to={taskPath(task)} state={originState('홈', '/')} className={styles.action} aria-label={`${task.id} ${task.title} ${label}`}>
          {label}
        </Link>
      }
    >
      {task.state === '리뷰 대기' ? null : <span className={styles.reason}>{reasonLine(task)}</span>}
    </RowFrame>
  )
}

export function InboxRow({ task, now, onAnswered }: { task: InboxTask; now: Date; onAnswered: (detail: TaskDetail) => void }) {
  if (task.state === '질문 있음') {
    return <QuestionRow task={task} now={now} onAnswered={onAnswered} />
  }
  return <LinkRow task={task} now={now} label={task.state === '리뷰 대기' ? '판정하기' : '보기'} />
}
