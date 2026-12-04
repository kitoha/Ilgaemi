import { useState } from 'react'
import { Link } from 'react-router'
import { useProjects, useSessions } from '../../api/queries'
import { withSubjectParticle } from '../../ui/particle'
import { readProjects } from '../home/inbox'
import { formatAgo } from '../sessions/format'
import { readSessions } from '../sessions/grouping'
import type { SessionSummary } from '../sessions/types'
import { useNow } from '../sessions/useNow'
import { CopyButton } from '../setup/CopyButton'
import { startCommand } from './startCommand'
import styles from './StartButton.module.css'

const CLOCK_TICK_MS = 15_000

type CopyResult = 'idle' | 'copied' | 'failed'

interface StartButtonProps {
  projectId: string
  taskId: string
  waitingOn: string[]
  tone?: 'filled' | 'gray'
}

function newestActiveSession(sessions: SessionSummary[], projectId: string, taskId: string): SessionSummary | undefined {
  return sessions
    .filter((session) => session.state === 'active' && session.projectId === projectId && session.taskId === taskId)
    .sort((left, right) => right.startedAt.localeCompare(left.startedAt))[0]
}

function CheckedIn({ session }: { session: SessionSummary }) {
  const now = useNow(CLOCK_TICK_MS)
  return (
    <p className={styles.checkedIn}>
      <span className={styles.dot} aria-hidden="true" />
      <strong>출근했어요</strong>
      <span className={styles.who}>
        {session.role === null ? '미배정' : `${session.role} 개미`} · {formatAgo(session.startedAt, now)}
      </span>
      <Link to="/sessions" className={styles.link}>
        세션 보기
      </Link>
    </p>
  )
}

function Waiting({ command, result, onCopyFailed }: { command: string; result: CopyResult; onCopyFailed: () => void }) {
  return (
    <div className={styles.waiting}>
      <p className={styles.waitingTitle}>
        <span className={styles.hollowDot} aria-hidden="true" />
        출근 기다리는 중
      </p>
      <p className={styles.message}>
        {result === 'failed' ? '직접 복사해 주세요.' : '명령을 복사했어요. 터미널에 붙여넣으면 개미가 출근해요.'}
      </p>
      <div className={styles.commandRow}>
        <code className={styles.command}>{command}</code>
        <CopyButton text={command} label="다시 복사" onFailure={onCopyFailed} />
      </div>
    </div>
  )
}

export function StartButton({ projectId, taskId, waitingOn, tone = 'filled' }: StartButtonProps) {
  const [result, setResult] = useState<CopyResult>('idle')
  const session = newestActiveSession(readSessions(useSessions().data), projectId, taskId)
  const severalProjects = readProjects(useProjects().data).length > 1
  const command = startCommand(taskId, severalProjects ? projectId : null)
  const blocked = waitingOn.length > 0

  async function copy() {
    try {
      await navigator.clipboard.writeText(command)
      setResult('copied')
    } catch {
      setResult('failed')
    }
  }

  function content() {
    if (session !== undefined) {
      return <CheckedIn session={session} />
    }
    if (!blocked && result !== 'idle') {
      return <Waiting command={command} result={result} onCopyFailed={() => setResult('failed')} />
    }
    return (
      <>
        <button type="button" className={styles.button} data-tone={tone} disabled={blocked} onClick={() => void copy()}>
          출근시키기
        </button>
        {blocked ? (
          <p className={styles.message}>
            {[...waitingOn.slice(0, -1), withSubjectParticle(waitingOn[waitingOn.length - 1] ?? '')].join(', ')} 끝나면 시작할 수 있어요.
          </p>
        ) : null}
      </>
    )
  }

  return (
    <div className={styles.start} aria-live="polite">
      {content()}
    </div>
  )
}
