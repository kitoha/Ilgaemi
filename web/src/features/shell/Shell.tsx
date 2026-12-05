import { useQuery } from '@tanstack/react-query'
import { useEffect, useMemo, useState } from 'react'
import { Outlet, useMatch } from 'react-router'
import { useStreamState } from '../../api/StreamProvider'
import { queryOptions } from '../../api/queries'
import { CharacterDialog } from '../characters/CharacterDialog'
import { pendingRoles } from '../characters/roleCharacters'
import { useRoleCharacters } from '../characters/useRoleCharacters'
import { readInbox, readProjects } from '../home/inbox'
import { useDirectionQuestions } from '../home/useDirectionQuestions'
import { readSessions } from '../sessions/grouping'
import { useShellBanner, type Banner } from './banners'
import { BannerStrip } from './BannerStrip'
import { DetailBar } from './DetailBar'
import { useHooksOffBanner } from './hooksBanner'
import { firstProjectId, readLastProjectId, rememberProjectId } from './lastProject'
import { Sidebar, type MenuId } from './Sidebar'
import styles from './Shell.module.css'

const updateBanner = (reload: () => void): Banner => ({
  id: 'build-updated',
  tone: 'info',
  message: '일개미가 업데이트됐어요. 새로고침해 주세요.',
  action: { label: '새로고침', onAction: reload },
})

function useCurrentProjectId(routeProjectId: string | undefined): string | null {
  const [remembered, setRemembered] = useState<string | null>(readLastProjectId)

  useEffect(() => {
    if (routeProjectId !== undefined) {
      rememberProjectId(routeProjectId)
      setRemembered(routeProjectId)
    }
  }, [routeProjectId])

  const projects = useQuery({ ...queryOptions.projects(), enabled: remembered === null && routeProjectId === undefined })
  return routeProjectId ?? remembered ?? firstProjectId(projects.data)
}

export function Shell() {
  const { status, updateAvailable } = useStreamState()
  const projectMatch = useMatch('/projects/:projectId/*')
  const detailMatch = useMatch('/projects/:projectId/tasks/:taskId')
  const projectId = useCurrentProjectId(projectMatch?.params.projectId)
  const sessions = useQuery(queryOptions.sessions())
  const inbox = useQuery(queryOptions.inbox())
  const projects = useQuery(queryOptions.projects())
  const directionQuestions = useDirectionQuestions(readProjects(projects.data).map((project) => project.id))
  const workingSessions = readSessions(sessions.data).filter(
    (session) => session.state === 'active' && session.filesEditedWithoutTask === 0,
  ).length

  const sidebarCounts: Partial<Record<MenuId, number>> = {}
  if (sessions.data !== undefined) {
    sidebarCounts.sessions = workingSessions
  }
  if (inbox.data !== undefined) {
    sidebarCounts.today = readInbox(inbox.data).length + directionQuestions.length
  }
  const currentProject = readProjects(projects.data).find((project) => project.id === projectId)
  if (currentProject !== undefined) {
    sidebarCounts.tasks = currentProject.total
  }

  const onSetupPage = useMatch('/setup') !== null
  const newRoles = pendingRoles(useRoleCharacters())
  useShellBanner(useHooksOffBanner(!onSetupPage))
  useShellBanner(useMemo(() => (updateAvailable ? updateBanner(() => window.location.reload()) : null), [updateAvailable]))

  return (
    <div className={styles.shell}>
      <Sidebar projectId={projectId} counts={sidebarCounts} connection={status} />
      <main className={styles.main}>
        <BannerStrip />
        {detailMatch?.params.projectId && detailMatch.params.taskId ? (
          <DetailBar projectId={detailMatch.params.projectId} taskId={detailMatch.params.taskId} />
        ) : null}
        <div className={styles.content}>
          <Outlet />
        </div>
      </main>
      {newRoles.length > 0 && !onSetupPage ? <CharacterDialog mode="new" roles={newRoles} onClose={() => undefined} /> : null}
    </div>
  )
}
