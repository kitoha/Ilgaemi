import { useQueries } from '@tanstack/react-query'
import { queryOptions } from '../../api/queries'
import { mergeRecent, readActivities, RECENT_ACTIVITY_LIMIT, type Activity } from './activity'

export interface RecentActivities {
  activities: Activity[]
  pending: boolean
  failed: boolean
  retry: () => void
}

export function useRecentActivities(projectIds: readonly string[]): RecentActivities {
  return useQueries({
    queries: projectIds.map((projectId) => queryOptions.activities(projectId, RECENT_ACTIVITY_LIMIT)),
    combine: (results) => ({
      activities: mergeRecent(results.map((result) => readActivities(result.data))),
      pending: results.some((result) => result.isPending),
      failed: results.some((result) => result.isError),
      retry: () => {
        for (const result of results) {
          if (result.isError) {
            void result.refetch()
          }
        }
      },
    }),
  })
}
