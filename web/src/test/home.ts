import type { InboxTask } from '../features/home/inbox'
import activitiesJson from './fixtures/home/activities.json?raw'
import inboxJson from './fixtures/home/inbox.json?raw'
import projectsJson from './fixtures/home/projects.json?raw'
import questionDetailJson from './fixtures/home/question-detail.json?raw'

const HOUR = 3_600_000

export function inboxItems(now = Date.now()): InboxTask[] {
  const items = JSON.parse(inboxJson) as (InboxTask & { waitingHours: number })[]
  return items.map(({ waitingHours, ...task }) => ({ ...task, waitingSince: now - waitingHours * HOUR }))
}

export const inboxOf = (items: InboxTask[]) => ({ counts: {}, projectErrors: [], items })

export const homeProjects = () => JSON.parse(projectsJson) as unknown
export const homeActivities = () => JSON.parse(activitiesJson) as unknown
export const questionDetail = () => JSON.parse(questionDetailJson) as { task: InboxTask; question: { text: string; options: string[] } | null }
