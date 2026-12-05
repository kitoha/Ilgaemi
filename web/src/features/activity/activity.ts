import type { components } from '../../api/schema'

export type Activity = components['schemas']['Activity']
export type ActivityList = components['schemas']['ActivityList']

export const RECENT_ACTIVITY_LIMIT = 30

export function readActivities(data: unknown): Activity[] {
  const activities = (data as Partial<ActivityList> | null | undefined)?.activities
  return Array.isArray(activities) ? activities : []
}

export function mergeRecent(lists: readonly (readonly Activity[])[]): Activity[] {
  return lists
    .flat()
    .sort((left, right) => right.at - left.at)
    .slice(0, RECENT_ACTIVITY_LIMIT)
}

const clockFormat = new Intl.DateTimeFormat('ko-KR', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })

export function activityTime(at: number, now: Date): string {
  const moment = new Date(at)
  const clock = clockFormat.format(moment)
  return moment.toDateString() === now.toDateString() ? clock : `${moment.getMonth() + 1}월 ${moment.getDate()}일 ${clock}`
}

export function activityActor(activity: Activity, showProject: boolean): string {
  const ant = activity.role == null ? '개미' : `${activity.role} 개미`
  return [showProject ? activity.projectId : null, ant, activity.taskId].filter((part) => part != null).join(' · ')
}
