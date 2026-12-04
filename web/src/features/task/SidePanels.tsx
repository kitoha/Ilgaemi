import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { mostSpecificStatus } from '../../ui/taskStatus'
import { formatDuration, shortSessionId } from '../sessions/format'
import type { SessionSummary } from '../sessions/types'
import type { TaskDetail } from '../board/columns'
import { formatMoment, type TimelineEntry } from './detail'
import styles from './TaskDetailPage.module.css'

const waitingStates = new Set(['질문 있음', '막힘', '리뷰 대기'])

function taskLink(projectId: string, id: string) {
  return `/projects/${encodeURIComponent(projectId)}/tasks/${encodeURIComponent(id)}`
}

function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className={styles.infoRow}>
      <dt>{label}</dt>
      <dd>{children}</dd>
    </div>
  )
}

export function InfoPanel({ detail, session, now }: { detail: TaskDetail; session: SessionSummary | null; now: Date }) {
  const { task } = detail
  const waited = waitingStates.has(task.state) && task.waitingSince !== null && task.waitingSince !== undefined ? formatDuration(now.getTime() - task.waitingSince) : null
  return (
    <section className={styles.side} aria-labelledby="info-title">
      <h2 className={styles.sideTitle} id="info-title">
        업무 정보
      </h2>
      <dl className={styles.info}>
        <Row label="담당">
          <span className={styles.ant}>
            <span className={styles.avatar} aria-hidden="true" />
            {task.role ? `${task.role} 개미` : '미배정'}
          </span>
        </Row>
        {task.deps.length === 0 ? null : (
          <Row label="선행 업무">
            <span className={styles.chips}>
              {task.deps.map((dep) => (
                <Link key={dep.id} to={taskLink(task.projectId, dep.id)} className={styles.depChip}>
                  {dep.id} <span data-done={dep.state === '완료'}>{dep.state == null ? '알 수 없음' : mostSpecificStatus(dep.state).label}</span>
                </Link>
              ))}
            </span>
          </Row>
        )}
        {session?.branch ? (
          <Row label="브랜치">
            <code className={styles.mono}>{session.branch}</code>
          </Row>
        ) : null}
        {session === null ? null : (
          <Row label="세션">
            <code className={styles.mono}>{shortSessionId(session.id)}</code> · {session.state === 'active' ? '일하는 중' : '퇴근함'}
          </Row>
        )}
        {detail.waitingTasks.length === 0 ? null : (
          <Row label="기다리는 업무">
            <span className={styles.chips}>
              {detail.waitingTasks.map((waiting) => (
                <Link key={waiting.id} to={taskLink(task.projectId, waiting.id)} className={styles.mono}>
                  {waiting.id}
                </Link>
              ))}
            </span>
          </Row>
        )}
        {waited === null ? null : <Row label="기다린 시간">{waited}</Row>}
      </dl>
    </section>
  )
}

export function TimelinePanel({ entries, now }: { entries: readonly TimelineEntry[]; now: Date }) {
  return (
    <section className={styles.side} aria-labelledby="timeline-title">
      <h2 className={styles.sideTitle} id="timeline-title">
        진행 기록
      </h2>
      {entries.length === 0 ? (
        <p className={styles.sideEmpty}>아직 기록이 없어요.</p>
      ) : (
        <ol className={styles.timeline}>
          {entries.map((entry) => (
            <li key={entry.key} className={styles.timelineItem} data-tone={entry.tone}>
              <span className={styles.timelineDot} aria-hidden="true" />
              <div className={styles.timelineHead}>
                <strong>{entry.title}</strong>
                <time dateTime={new Date(entry.at).toISOString()}>{formatMoment(entry.at, now)}</time>
              </div>
              {entry.text === null || entry.text === '' ? null : <p>{entry.text}</p>}
            </li>
          ))}
        </ol>
      )}
    </section>
  )
}
