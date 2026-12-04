import { ErrorState } from '../../ui/ErrorState'
import { activityActor, activityTime } from './activity'
import { useRecentActivities } from './useRecentActivities'
import styles from './ActivityStream.module.css'

export function ActivityStream({ projectIds, now }: { projectIds: readonly string[]; now: Date }) {
  const { activities, pending, failed, retry } = useRecentActivities(projectIds)
  if (failed) {
    return <ErrorState title="활동을 불러오지 못했어요" message="잠시 뒤 다시 시도해 주세요." onRetry={retry} />
  }
  if (pending) {
    return <p className={styles.note}>불러오는 중이에요.</p>
  }
  if (activities.length === 0) {
    return <p className={styles.note}>아직 활동이 없어요. 개미가 출근하면 한 줄씩 쌓여요.</p>
  }
  return (
    <ul className={styles.list} tabIndex={0} aria-label="최근 활동">
      {activities.map((activity) => (
        <li key={`${activity.projectId}/${activity.id}`} className={styles.item} data-failed={activity.failed}>
          <span className={styles.meta}>
            <time dateTime={new Date(activity.at).toISOString()}>{activityTime(activity.at, now)}</time> {activityActor(activity, projectIds.length > 1)}
          </span>
          <span className={styles.text}>
            {activity.text}
            {activity.count > 1 ? ` ×${activity.count}` : ''}
          </span>
        </li>
      ))}
    </ul>
  )
}
