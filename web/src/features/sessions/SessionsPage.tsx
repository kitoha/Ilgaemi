import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { isApiError } from '../../api/client'
import { useSessions } from '../../api/queries'
import { ErrorState } from '../../ui/ErrorState'
import { CharacterFace } from '../characters/CharacterFace'
import { characterOf } from '../characters/roleCharacters'
import { useRoleCharacters } from '../characters/useRoleCharacters'
import { groupSessions, readSessions } from './grouping'
import { formatAgo, formatClock, formatDuration, shortSessionId } from './format'
import type { SessionSummary } from './types'
import { useNow } from './useNow'
import styles from './SessionsPage.module.css'

const CLOCK_TICK_MS = 15_000

function antName(session: SessionSummary): string {
  return session.role === null ? '미배정' : `${session.role} 개미`
}

function taskPath(session: SessionSummary): string | null {
  return session.taskId === null
    ? null
    : `/projects/${encodeURIComponent(session.projectId)}/tasks/${encodeURIComponent(session.taskId)}`
}

function Chevron() {
  return (
    <svg className={styles.chevron} width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M6 3.5 10.5 8 6 12.5" />
    </svg>
  )
}

function RowShell({ session, children }: { session: SessionSummary; children: ReactNode }) {
  const path = taskPath(session)
  return (
    <li className={styles.item}>
      {path === null ? (
        <div className={styles.row}>{children}</div>
      ) : (
        <Link className={`${styles.row} ${styles.rowLink}`} to={path}>
          {children}
          <Chevron />
        </Link>
      )}
    </li>
  )
}

function TaskLabel({ session }: { session: SessionSummary }) {
  if (session.taskId === null) {
    return <span className={styles.noTask}>업무 연결 없음</span>
  }
  return (
    <>
      <span className={styles.taskId}>{session.taskId}</span>
      {session.taskTitle === null ? null : <span className={styles.taskTitle}>{session.taskTitle}</span>}
    </>
  )
}

function SessionAvatar({ session }: { session: SessionSummary }) {
  const character = characterOf(useRoleCharacters(), session.projectId, session.role)
  return character === null ? <span className={styles.avatar} aria-hidden="true" /> : <CharacterFace character={character} size={38} />
}

function lastToolLine(session: SessionSummary, now: Date): string {
  if (session.lastTool === null) {
    return '아직 도구를 쓰지 않았어요'
  }
  const { tool, target, at } = session.lastTool
  return [tool, target, formatAgo(at, now)].filter((part) => part !== null && part !== '').join(' · ')
}

function WorkingRow({ session, now }: { session: SessionSummary; now: Date }) {
  const elapsed = now.getTime() - new Date(session.startedAt).getTime()
  return (
    <RowShell session={session}>
      <SessionAvatar session={session} />
      <span className={styles.main}>
        <span className={styles.headline}>
          <strong className={styles.ant}>{antName(session)}</strong>
          <TaskLabel session={session} />
        </span>
        <span className={styles.meta}>
          {lastToolLine(session, now)}
          {session.branch === null ? null : (
            <>
              {' · '}
              <code className={styles.code}>{session.branch}</code>
            </>
          )}
        </span>
      </span>
      <span className={styles.side}>
        <span className={styles.sideStrong}>{formatDuration(elapsed)}</span>
      </span>
    </RowShell>
  )
}

function AttentionRow({ session, now }: { session: SessionSummary; now: Date }) {
  const ended = session.state === 'ended' && session.endedAt !== null
  return (
    <RowShell session={session}>
      <span className={styles.badgeCell}>
        <span className={styles.badge}>
          <span className={styles.dot} aria-hidden="true" />
          업무 연결 없음
        </span>
      </span>
      <span className={styles.main}>
        <span className={styles.attentionTitle}>업무 없이 파일 {session.filesEditedWithoutTask}개를 고쳤어요</span>
        <span className={styles.meta}>
          세션 <code className={styles.code}>{shortSessionId(session.id)}</code>
          {session.branch === null ? null : (
            <>
              {' · 브랜치 '}
              <code className={styles.code}>{session.branch}</code>
            </>
          )}
          {ended && session.endedAt !== null
            ? ` · ${formatAgo(session.endedAt, now)} 끝남`
            : ` · ${formatAgo(session.lastEventAt, now)} 마지막 활동`}
        </span>
      </span>
    </RowShell>
  )
}

function EndedRow({ session }: { session: SessionSummary }) {
  return (
    <RowShell session={session}>
      <SessionAvatar session={session} />
      <span className={styles.main}>
        <span className={styles.headline}>
          <strong className={styles.ant}>{antName(session)}</strong>
          <TaskLabel session={session} />
        </span>
        <span className={styles.meta}>퇴근 · {formatDuration(session.elapsedMillis)} 일했어요</span>
      </span>
      <span className={styles.side}>
        {session.endedAt === null ? null : <span className={styles.sideTime}>{formatClock(session.endedAt)}</span>}
      </span>
    </RowShell>
  )
}

function Group({ id, title, unit, count, children }: { id: string; title: string; unit: string; count: number; children: ReactNode }) {
  return (
    <section className={styles.group} aria-labelledby={id}>
      <div className={styles.groupHead}>
        <h2 id={id} className={styles.groupTitle}>{title}</h2>
        <span className={styles.groupCount}>{count}{unit}</span>
      </div>
      <ul className={styles.list}>{children}</ul>
    </section>
  )
}

function EmptyNotice() {
  return (
    <p className={styles.empty}>
      연결된 세션이 없어요. <code>ilgaemi start &lt;업무ID&gt;</code>로 시작해 보세요.
    </p>
  )
}

export function SessionsPage() {
  const now = useNow(CLOCK_TICK_MS)
  const query = useSessions()
  const groups = groupSessions(readSessions(query.data), now)
  const total = groups.working.length + groups.attention.length + groups.endedToday.length

  let body: ReactNode
  if (query.isPending) {
    body = <p className={styles.notice} role="status">세션을 불러오는 중이에요.</p>
  } else if (query.isError && query.data === undefined) {
    body = (
      <ErrorState
        title="세션을 불러오지 못했어요"
        message={isApiError(query.error) && query.error.detail !== '' ? query.error.detail : '일개미 데몬에 연결할 수 없어요. 데몬이 켜져 있는지 확인해 주세요.'}
        onRetry={() => void query.refetch()}
      />
    )
  } else if (total === 0) {
    body = <EmptyNotice />
  } else {
    body = (
      <>
        {groups.working.length > 0 ? (
          <Group id="sessions-working" title="일하는 중" unit="개" count={groups.working.length}>
            {groups.working.map((session) => <WorkingRow key={session.id} session={session} now={now} />)}
          </Group>
        ) : null}
        {groups.attention.length > 0 ? (
          <Group id="sessions-attention" title="확인이 필요한 세션" unit="건" count={groups.attention.length}>
            {groups.attention.map((session) => <AttentionRow key={session.id} session={session} now={now} />)}
          </Group>
        ) : null}
        {groups.endedToday.length > 0 ? (
          <Group id="sessions-ended" title="오늘 끝남" unit="개" count={groups.endedToday.length}>
            {groups.endedToday.map((session) => <EndedRow key={session.id} session={session} />)}
          </Group>
        ) : null}
      </>
    )
  }

  return (
    <section>
      <header className={styles.header}>
        <h1 className={styles.title}>세션</h1>
        {query.data === undefined ? null : (
          <p className={styles.summary}>
            일하는 중 {groups.working.length} · 확인이 필요한 세션 {groups.attention.length} · 오늘 끝남 {groups.endedToday.length}
          </p>
        )}
      </header>
      {body}
    </section>
  )
}
