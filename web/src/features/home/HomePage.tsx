import { Link, Navigate } from 'react-router'
import { isApiError } from '../../api/client'
import { useInbox, useProjects, useSessions, useSetup } from '../../api/queries'
import { ErrorState } from '../../ui/ErrorState'
import { NewTaskButton } from '../newTask/NewTaskButton'
import { formatAgo } from '../sessions/format'
import { readSessions } from '../sessions/grouping'
import type { SessionSummary } from '../sessions/types'
import { useNow } from '../sessions/useNow'
import { isSetupComplete, readSetup } from '../setup/steps'
import {
  doneCount,
  gradeBadge,
  oldestFirst,
  projectCountLine,
  readInbox,
  readProjects,
  reasonLine,
  stateTone,
  taskPath,
  waitingLabel,
  type InboxTask,
  type ProjectSummary,
  type Tone,
} from './inbox'
import styles from './HomePage.module.css'

const CLOCK_TICK_MS = 15_000

function Badge({ tone, children }: { tone: Tone; children: string }) {
  return (
    <span className={styles.badge} data-tone={tone}>
      <span className={styles.dot} aria-hidden="true" />
      {children}
    </span>
  )
}

function InboxRow({ task, now }: { task: InboxTask; now: Date }) {
  const grade = gradeBadge(task)
  const waiting = waitingLabel(task, now)
  const isQuestion = task.state === '질문 있음'
  return (
    <li className={styles.row}>
      <span className={styles.stateCell}>
        <Badge tone={stateTone(task.state)}>{task.state}</Badge>
      </span>
      <span className={styles.main}>
        <span className={styles.headline}>
          <span className={styles.taskId}>{task.id}</span>
          <span className={styles.taskTitle}>{task.title}</span>
          {grade === null ? null : <Badge tone={grade.tone}>{grade.label}</Badge>}
        </span>
        <span className={styles.reason}>{reasonLine(task)}</span>
      </span>
      <span className={styles.side}>
        {waiting === null ? null : <span className={styles.waiting}>{waiting}</span>}
        <Link to={taskPath(task)} className={isQuestion ? styles.primaryAction : styles.action} aria-label={`${task.id} ${task.title} ${isQuestion ? '답변' : '보기'}`}>
          {isQuestion ? '답변' : '보기'}
        </Link>
      </span>
    </li>
  )
}

function antName(session: SessionSummary): string {
  return session.role === null ? '미배정' : `${session.role} 개미`
}

function toolLine(session: SessionSummary, now: Date): string {
  if (session.lastTool === null || session.lastTool === undefined) {
    return '아직 도구를 쓰지 않았어요'
  }
  const { tool, target, at } = session.lastTool
  return [tool, target, formatAgo(at, now)].filter((part) => part !== null && part !== '').join(' · ')
}

function WorkingCard({ session, now }: { session: SessionSummary; now: Date }) {
  return (
    <li className={styles.antCard}>
      <span className={styles.avatar} aria-hidden="true" />
      <span className={styles.antMain}>
        <span className={styles.headline}>
          <strong className={styles.antName}>{antName(session)}</strong>
          {session.taskId === null ? null : <span className={styles.taskId}>{session.taskId}</span>}
        </span>
        <span className={styles.antTask}>{session.taskTitle ?? '업무 연결 없음'}</span>
        <span className={styles.antTool}>{toolLine(session, now)}</span>
      </span>
    </li>
  )
}

function ProjectCard({ project }: { project: ProjectSummary }) {
  const done = doneCount(project)
  const ratio = project.total === 0 ? 0 : Math.min(100, Math.round((done / project.total) * 100))
  const counts = projectCountLine(project)
  return (
    <li className={styles.projectCard}>
      <div className={styles.projectMain}>
        <div className={styles.headline}>
          <strong className={styles.projectName}>{project.id}</strong>
          <span className={styles.projectTotal}>
            {project.total}개 중 {done}개 완료
          </span>
        </div>
        {project.error ? (
          <p className={styles.projectError}>{project.error}</p>
        ) : (
          <p className={styles.projectNext}>
            {project.nextTodo === null || project.nextTodo === undefined ? (
              '다음 할 일이 없어요'
            ) : (
              <>
                다음 할 일 · <span className={styles.taskId}>{project.nextTodo.id}</span> {project.nextTodo.title ?? ''}
              </>
            )}
          </p>
        )}
      </div>
      <div className={styles.projectStats}>
        <div className={styles.bar} role="progressbar" aria-label={`${project.id} 완료 비율`} aria-valuemin={0} aria-valuemax={100} aria-valuenow={ratio}>
          <span className={styles.barFill} style={{ width: `${ratio}%` }} />
        </div>
        {counts === '' ? null : <p className={styles.counts}>{counts}</p>}
      </div>
    </li>
  )
}

function unreachableMessage(error: unknown): string {
  return isApiError(error) && error.status !== 0
    ? '불러오지 못했어요. 잠시 뒤 다시 시도해 주세요.'
    : '일개미 데몬에 연결할 수 없어요. 데몬이 켜져 있는지 확인해 주세요.'
}

export function HomePage() {
  const now = useNow(CLOCK_TICK_MS)
  const inbox = useInbox()
  const projects = useProjects()
  const sessions = useSessions()
  const setup = readSetup(useSetup().data)

  const tasks = oldestFirst(readInbox(inbox.data))
  const working = readSessions(sessions.data).filter((session) => session.state === 'active' && session.filesEditedWithoutTask === 0)
  const projectList = readProjects(projects.data)

  if (setup !== null && !isSetupComplete(setup)) {
    return <Navigate to="/setup" replace />
  }

  if (inbox.isError) {
    return (
      <section>
        <h1 className={styles.title}>오늘 볼 것</h1>
        <ErrorState title="오늘 볼 것을 불러오지 못했어요" message={unreachableMessage(inbox.error)} onRetry={() => void inbox.refetch()} />
      </section>
    )
  }

  const loading = inbox.isPending
  return (
    <section aria-busy={loading}>
      <header className={styles.header}>
        <div>
          <h1 className={styles.title}>오늘 볼 것</h1>
          <p className={styles.summary}>
            {loading
              ? '불러오는 중이에요.'
              : `디렉터가 확인할 업무 ${tasks.length}건. ${working.length > 0 ? `개미 ${working.length}마리가 일하는 중이에요.` : '지금 일하는 개미는 없어요.'}`}
          </p>
        </div>
        <NewTaskButton />
      </header>

      <section className={styles.group} aria-labelledby="home-inbox">
        <div className={styles.groupHead}>
          <h2 id="home-inbox" className={styles.groupTitle}>
            오늘 볼 것
          </h2>
          {tasks.length > 0 ? <span className={styles.groupNote}>오래 기다린 순</span> : null}
        </div>
        {loading ? null : tasks.length === 0 ? (
          <div className={styles.empty}>
            <p className={styles.emptyTitle}>오늘 볼 것이 없어요</p>
            <p className={styles.emptyText}>질문이나 리뷰 요청이 오면 여기 보여요.</p>
          </div>
        ) : (
          <ul className={styles.list}>
            {tasks.map((task) => (
              <InboxRow key={`${task.projectId}/${task.id}`} task={task} now={now} />
            ))}
          </ul>
        )}
      </section>

      <section className={styles.group} aria-labelledby="home-working">
        <div className={styles.groupHead}>
          <h2 id="home-working" className={styles.groupTitle}>
            지금 일하는 개미
          </h2>
          <Link to="/sessions" className={styles.groupLink}>
            세션 모두 보기
          </Link>
        </div>
        {working.length === 0 ? (
          <p className={styles.emptyLine}>지금 일하는 개미가 없어요.</p>
        ) : (
          <ul className={styles.antGrid}>
            {working.map((session) => (
              <WorkingCard key={session.id} session={session} now={now} />
            ))}
          </ul>
        )}
      </section>

      <section className={styles.group} aria-labelledby="home-projects">
        <div className={styles.groupHead}>
          <h2 id="home-projects" className={styles.groupTitle}>
            프로젝트
          </h2>
        </div>
        {projectList.length === 0 ? (
          <p className={styles.emptyLine}>등록된 프로젝트가 없어요.</p>
        ) : (
          <ul className={styles.projectList}>
            {projectList.map((project) => (
              <ProjectCard key={project.id} project={project} />
            ))}
          </ul>
        )}
      </section>
    </section>
  )
}
