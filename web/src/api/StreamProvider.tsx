import { useQueryClient } from '@tanstack/react-query'
import { createContext, useContext, useEffect, useMemo, useSyncExternalStore, type ReactNode } from 'react'
import { useNavigate } from 'react-router'
import { StreamManager, type StreamState } from './stream'

const idleState: StreamState = { status: 'idle', updateAvailable: false }
const StreamContext = createContext<StreamManager | null>(null)

export function StreamProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const manager = useMemo(
    () =>
      new StreamManager({
        queryClient,
        onUnauthorized: () => {
          void navigate('/auth-required')
        },
      }),
    [queryClient, navigate],
  )

  useEffect(() => {
    manager.start()
    return () => {
      manager.stop()
    }
  }, [manager])

  return <StreamContext.Provider value={manager}>{children}</StreamContext.Provider>
}

export function useStreamState(): StreamState {
  const manager = useContext(StreamContext)
  return useSyncExternalStore(
    (listener) => (manager ? manager.subscribe(listener) : () => {}),
    () => (manager ? manager.getState() : idleState),
  )
}
