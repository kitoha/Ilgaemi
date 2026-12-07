import { useState } from 'react'
import { Link } from 'react-router'
import { describeError } from '../../api/errors'
import { gradeBadge, stateTone, taskPath } from '../home/inbox'
import { StartButton } from '../start/StartButton'
import { useApprove } from './actions'
import { approvedLabel, blockedReason, canDecideOnCard, pendingDeps, type BoardTask } from './columns'
import { RejectDialog } from './RejectDialog'
import styles from './BoardPage.module.css'

function antName(role: string | null | undefined): string {
  return role ? `${role} 개미` : '미배정'
}

function Badge({ tone, children }: { tone: string; children: string }) {
  return (
    <span className={styles.badge} data-tone={tone}>
      <span className={styles.dot} aria-hidden="true" />
      {children}
    </span>
  )
}

function DecisionActions({ task }: { task: BoardTask }) {
  const approve = useApprove()
  const [rejecting, setRejecting] = useState(false)
  return (
    <>
      <div className={styles.decision}>
        <button type="button" className={styles.reject} disabled={approve.isPending} onClick={() => setRejecting(true)}>
          반려
        </button>
        <button
          type="button"
          className={styles.approve}
          disabled={approve.isPending}
          onClick={() => approve.mutate({ target: { projectId: task.projectId, taskId: task.id }, input: undefined })}
        >
          승인
        </button>
      </div>
      {approve.isError ? (
        <p className={styles.cardError} role="alert">
          {describeError(approve.error)}
        </p>
      ) : null}
      {rejecting ? (
        <RejectDialog projectId={task.projectId} taskId={task.id} title={task.title} onClose={() => setRejecting(false)} />
      ) : null}
    </>
  )
}

function ReviewActions({ task }: { task: BoardTask }) {
  if (canDecideOnCard(task)) {
    return <DecisionActions task={task} />
  }
  return (
    <Link to={taskPath(task)} className={styles.detail}>
      자세히 보기
    </Link>
  )
}

function Reason({ task, now }: { task: BoardTask; now: Date }) {
  if (task.state === '선행 대기') {
    const pending = pendingDeps(task)
    if (pending.length === 0) {
      return null
    }
    return (
      <p className={styles.reason}>
        {pending.map((dep, index) => (
          <span key={dep.id}>
            {index > 0 ? ' ' : null}
            <Link to={`/projects/${encodeURIComponent(task.projectId)}/tasks/${encodeURIComponent(dep.id)}`} className={styles.depLink}>
              {dep.id}
            </Link>
          </span>
        ))}{' '}
        완료를 기다려요
      </p>
    )
  }
  if (task.state === '질문 있음' || task.state === '막힘') {
    const reason = blockedReason(task)
    return reason === null ? null : <p className={styles.reason}>{reason}</p>
  }
  if (task.state === '리뷰 대기') {
    const reason = blockedReason(task)
    return reason === null ? null : (
      <p className={styles.reason} data-tone={task.grade === 'verified' ? undefined : 'warn'}>
        {reason}
      </p>
    )
  }
  if (task.state === '완료') {
    const label = approvedLabel(task.waitingSince, now)
    return label === null ? null : <p className={styles.reason}>{label}</p>
  }
  return null
}

function startableOnCard(task: BoardTask): boolean {
  return !task.documentError && (task.state === '할 일' || task.state === '선행 대기')
}

export function TaskCard({ task, now }: { task: BoardTask; now: Date }) {
  const grade = gradeBadge(task)
  const stateBadge = task.state === '질문 있음' || task.state === '막힘' ? { label: task.state, tone: stateTone(task.state) } : null
  const waitingBadge = task.state === '선행 대기' ? { label: '대기', tone: 'neutral' } : null
  const badge = grade ?? stateBadge ?? waitingBadge
  return (
    <li className={styles.card}>
      {task.documentError ? <Badge tone="blocked">문서 오류</Badge> : badge === null ? null : <Badge tone={badge.tone}>{badge.label}</Badge>}
      <span className={styles.cardId}>{task.id}</span>
      <h3 className={styles.cardTitle}>
        <Link to={taskPath(task)}>{task.title}</Link>
      </h3>
      <Reason task={task} now={now} />
      <p className={styles.ant}>
        <span className={styles.avatar} aria-hidden="true" />
        {antName(task.role)}
      </p>
      {task.state === '리뷰 대기' ? <ReviewActions task={task} /> : null}
      {startableOnCard(task) ? (
        <div className={styles.start}>
          <StartButton projectId={task.projectId} taskId={task.id} waitingOn={pendingDeps(task).map((dep) => dep.id)} tone="gray" />
        </div>
      ) : null}
    </li>
  )
}
