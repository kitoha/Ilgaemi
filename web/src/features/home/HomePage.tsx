import { lazy, Suspense, useState } from 'react'
import { Link, Navigate } from 'react-router'
import { isApiError } from '../../api/client'
import { useInbox, useProjects, useSessions, useSetup } from '../../api/queries'
import { ErrorState } from '../../ui/ErrorState'
import { ActivityStream } from '../activity/ActivityStream'
import { NewTaskButton } from '../newTask/NewTaskButton'
import { readSessions } from '../sessions/grouping'
import { useNow } from '../sessions/useNow'
import { isSetupComplete, readSetup } from '../setup/steps'
import { WrapUpButtons } from '../wrapUp/WrapUpButtons'
import { answeredMessage } from './answered'
import { DirectionRow } from './DirectionRow'
import { InboxRow } from './InboxRow'
import { doneCount, oldestFirst, projectCountLine, readInbox, readProjects, type ProjectSummary } from './inbox'
import { useDirectionQuestions } from './useDirectionQuestions'
import styles from './HomePage.module.css'

const CLOCK_TICK_MS = 15_000

const OfficePanel = lazy(() => import('./OfficePanel'))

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
            {project.total}개 중 {done}개 끝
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
        <div className={styles.bar} role="progressbar" aria-label={`${project.id} 끝난 비율`} aria-valuemin={0} aria-valuemax={100} aria-valuenow={ratio}>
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
  const [announcement, setAnnouncement] = useState('')

  const tasks = oldestFirst(readInbox(inbox.data))
  const working = readSessions(sessions.data).filter((session) => session.state === 'active' && session.filesEditedWithoutTask === 0)
  const projectList = readProjects(projects.data)
  const projectIds = projectList.map((project) => project.id)
  const directions = useDirectionQuestions(projectIds)
  const waitingCount = tasks.length + directions.length

  if (setup !== null && !isSetupComplete(setup)) {
    return <Navigate to="/setup" replace />
  }

  if (inbox.isError) {
    return (
      <section>
        <h1 className={styles.title}>홈</h1>
        <ErrorState title="홈을 불러오지 못했어요" message={unreachableMessage(inbox.error)} onRetry={() => void inbox.refetch()} />
      </section>
    )
  }

  const loading = inbox.isPending
  return (
    <section aria-busy={loading}>
      <header className={styles.header}>
        <div>
          <h1 className={styles.title}>홈</h1>
          <p className={styles.summary}>
            {loading
              ? '불러오는 중이에요.'
              : `확인할 일 ${waitingCount}건 · ${working.length > 0 ? `개미 ${working.length}마리가 일하는 중이에요.` : '지금 일하는 개미는 없어요.'}`}
          </p>
        </div>
        <div className={styles.headerActions}>
          <WrapUpButtons projectIds={projectIds} />
          <NewTaskButton />
        </div>
      </header>

      <section className={styles.group} aria-labelledby="home-inbox">
        <div className={styles.groupHead}>
          <h2 id="home-inbox" className={styles.groupTitle}>
            나에게 온 일
          </h2>
          {tasks.length > 0 ? <span className={styles.groupNote}>오래 기다린 순</span> : null}
        </div>
        <p className={styles.announcement} aria-live="polite">
          {announcement}
        </p>
        {loading ? null : waitingCount === 0 ? (
          <div className={styles.empty}>
            <p className={styles.emptyTitle}>지금은 할 게 없어요</p>
            <p className={styles.emptyText}>질문이나 판정할 일이 생기면 여기에 와요.</p>
          </div>
        ) : (
          <ul className={styles.list}>
            {directions.map((question) => (
              <DirectionRow
                key={`direction/${question.projectId}`}
                question={question}
                showProject={projectIds.length > 1}
                onAnswered={() => setAnnouncement(`답을 ${question.taskId} 업무에 적었어요.`)}
              />
            ))}
            {tasks.map((task) => (
              <InboxRow
                key={`${task.projectId}/${task.id}`}
                task={task}
                now={now}
                onAnswered={(detail) => setAnnouncement(answeredMessage(detail.task.id, detail.task.state))}
              />
            ))}
          </ul>
        )}
      </section>

      <div className={styles.live}>
        <section className={styles.liveColumn} aria-labelledby="home-activity">
          <div className={styles.groupHead}>
            <h2 id="home-activity" className={styles.groupTitle}>
              활동
            </h2>
          </div>
          <div className={styles.activityBody}>
            <ActivityStream projectIds={projectIds} now={now} />
          </div>
        </section>
        <section className={styles.liveColumn} aria-labelledby="home-office">
          <div className={styles.groupHead}>
            <h2 id="home-office" className={styles.groupTitle}>
              라이브 오피스
            </h2>
            <Link to="/office" className={styles.groupLink}>
              크게 보기
            </Link>
          </div>
          <Suspense fallback={<p className={styles.emptyLine}>불러오는 중이에요.</p>}>
            <OfficePanel />
          </Suspense>
        </section>
      </div>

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
