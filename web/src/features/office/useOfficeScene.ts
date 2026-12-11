import { useQuery } from '@tanstack/react-query'
import { useMemo } from 'react'
import { useInbox, useProjects, useSessions } from '../../api/queries'
import type { RoleCharacter } from '../characters/roleCharacters'
import { useRoleCharacters } from '../characters/useRoleCharacters'
import { readInbox, readProjects, type ProjectSummary } from '../home/inbox'
import { readSessions } from '../sessions/grouping'
import type { SessionSummary } from '../sessions/types'
import { useNow } from '../sessions/useNow'
import { officeAssetsQuery } from './assetsQuery'
import { officeLayout, workspaceRooms, type Room } from './layout'
import { placeSessions, type Placement } from './scene'

const CLOCK_TICK_MS = 60_000

export function prefersReducedMotion(): boolean {
  return typeof window.matchMedia === 'function' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
}

export interface OfficeScene {
  roles: RoleCharacter[]
  assets: ReturnType<typeof useQuery<Awaited<ReturnType<typeof officeAssetsQuery.queryFn>>>>
  projects: ProjectSummary[]
  sessions: SessionSummary[]
  placements: Placement[]
  ready: boolean
  roomTitle: (room: Room) => string
}

export function useOfficeScene(): OfficeScene {
  const roles = useRoleCharacters()
  const now = useNow(CLOCK_TICK_MS)
  const assets = useQuery(officeAssetsQuery)
  const projectsQuery = useProjects()
  const sessionsQuery = useSessions()
  const inboxQuery = useInbox()
  const sessionsData = sessionsQuery.data
  const inboxData = inboxQuery.data
  const projects = readProjects(projectsQuery.data)
  const projectIds = projects.map((project) => project.id)
  const projectKey = projectIds.join('\n')
  const minute = Math.floor(now.getTime() / CLOCK_TICK_MS) * CLOCK_TICK_MS
  const placements = useMemo<Placement[]>(
    () => placeSessions(readSessions(sessionsData), readInbox(inboxData), projectKey === '' ? [] : projectKey.split('\n'), officeLayout, new Date(minute), roles),
    [sessionsData, inboxData, projectKey, minute, roles],
  )

  function roomTitle(room: Room): string {
    return room.kind === 'workspace' ? (projectIds[workspaceRooms(officeLayout).indexOf(room)] ?? room.label) : room.label
  }

  return {
    roles,
    assets,
    projects,
    sessions: readSessions(sessionsData),
    placements,
    ready: !projectsQuery.isPending && !sessionsQuery.isPending && !inboxQuery.isPending,
    roomTitle,
  }
}
