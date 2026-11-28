import { QueryCache, QueryClient } from '@tanstack/react-query'
import { isApiError, isUnauthorized } from './client'

const maxRetries = 2

export function createQueryClient(onUnauthorized: () => void = () => {}): QueryClient {
  return new QueryClient({
    queryCache: new QueryCache({
      onError: (error) => {
        if (isUnauthorized(error)) {
          onUnauthorized()
        }
      },
    }),
    defaultOptions: {
      queries: {
        staleTime: 30_000,
        refetchOnWindowFocus: false,
        retry: (failureCount, error) => {
          if (isApiError(error) && error.status >= 400 && error.status < 500) {
            return false
          }
          return failureCount < maxRetries
        },
      },
    },
  })
}
