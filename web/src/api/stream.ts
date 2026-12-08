import type { QueryClient } from '@tanstack/react-query'
import { apiFetch, isUnauthorized } from './client'
import { parseStreamEvent, streamEventNames, type StreamEvent } from './events'
import { createInvalidationBatcher, keysToInvalidate, type InvalidationBatcher } from './invalidation'

export type StreamStatus = 'idle' | 'connecting' | 'open' | 'reconnecting' | 'paused' | 'unauthorized'

export interface StreamState {
  status: StreamStatus
  updateAvailable: boolean
}

export interface EventSourceLike {
  readonly readyState: number
  onopen: ((event: Event) => void) | null
  onerror: ((event: Event) => void) | null
  addEventListener(type: string, listener: (event: MessageEvent<string>) => void): void
  close(): void
}

export type InvalidatingClient = Pick<QueryClient, 'invalidateQueries' | 'isFetching'>

export interface VisibilitySource {
  readonly hidden: boolean
  addEventListener(type: 'visibilitychange', listener: () => void): void
  removeEventListener(type: 'visibilitychange', listener: () => void): void
}

export interface StreamManagerOptions {
  queryClient: InvalidatingClient
  createEventSource?: (url: string) => EventSourceLike
  visibility?: VisibilitySource
  pageBuildId?: string
  probeAuth?: () => Promise<boolean>
  onUnauthorized?: () => void
  url?: string
  batcher?: InvalidationBatcher
}

export const streamUrl = '/api/stream'
export const initialBackoffMs = 1000
export const maxBackoffMs = 30_000
export const silenceTimeoutMs = 45_000

export function backoffDelayMs(attempt: number): number {
  return Math.min(initialBackoffMs * 2 ** attempt, maxBackoffMs)
}

export function readPageBuildId(doc: Document = document): string {
  return doc.querySelector('meta[name="ilgaemi-build-id"]')?.getAttribute('content')?.trim() ?? ''
}

async function probeAuthenticated(): Promise<boolean> {
  try {
    await apiFetch('/api/projects')
    return true
  } catch (error) {
    return !isUnauthorized(error)
  }
}

export class StreamManager {
  private readonly queryClient: InvalidatingClient
  private readonly createEventSource: (url: string) => EventSourceLike
  private readonly visibility: VisibilitySource
  private readonly pageBuildId: string
  private readonly probeAuth: () => Promise<boolean>
  private readonly onUnauthorized: () => void
  private readonly url: string
  private readonly batcher: InvalidationBatcher
  private readonly listeners = new Set<() => void>()

  private source: EventSourceLike | null = null
  private lastEventId: string | null = null
  private attempt = 0
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null
  private silenceTimer: ReturnType<typeof setTimeout> | null = null
  private started = false
  private state: StreamState = { status: 'idle', updateAvailable: false }

  private readonly handleVisibilityChange = () => {
    if (!this.started) {
      return
    }
    if (this.visibility.hidden) {
      this.pause()
    } else if (this.state.status === 'paused') {
      this.connect()
    }
  }

  constructor(options: StreamManagerOptions) {
    this.queryClient = options.queryClient
    this.createEventSource = options.createEventSource ?? ((url) => new EventSource(url))
    this.visibility = options.visibility ?? document
    this.pageBuildId = options.pageBuildId ?? readPageBuildId()
    this.probeAuth = options.probeAuth ?? probeAuthenticated
    this.onUnauthorized = options.onUnauthorized ?? (() => {})
    this.url = options.url ?? streamUrl
    this.batcher = options.batcher ?? createInvalidationBatcher(options.queryClient)
  }

  getState = (): StreamState => this.state

  subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener)
    return () => {
      this.listeners.delete(listener)
    }
  }

  start(): void {
    if (this.started) {
      return
    }
    this.started = true
    this.visibility.addEventListener('visibilitychange', this.handleVisibilityChange)
    if (this.visibility.hidden) {
      this.setStatus('paused')
    } else {
      this.connect()
    }
  }

  stop(): void {
    this.started = false
    this.visibility.removeEventListener('visibilitychange', this.handleVisibilityChange)
    this.teardown()
    this.batcher.dispose()
    this.setStatus('idle')
  }

  private setState(next: Partial<StreamState>): void {
    this.state = { ...this.state, ...next }
    for (const listener of this.listeners) {
      listener()
    }
  }

  private setStatus(status: StreamStatus): void {
    if (this.state.status !== status) {
      this.setState({ status })
    }
  }

  private teardown(): void {
    if (this.reconnectTimer !== null) {
      clearTimeout(this.reconnectTimer)
      this.reconnectTimer = null
    }
    this.clearSilenceTimer()
    if (this.source) {
      this.source.onopen = null
      this.source.onerror = null
      this.source.close()
      this.source = null
    }
  }

  private clearSilenceTimer(): void {
    if (this.silenceTimer !== null) {
      clearTimeout(this.silenceTimer)
      this.silenceTimer = null
    }
  }

  private armSilenceTimer(): void {
    this.clearSilenceTimer()
    this.silenceTimer = setTimeout(() => {
      this.silenceTimer = null
      this.fail()
    }, silenceTimeoutMs)
  }

  private connect(): void {
    this.teardown()
    this.setStatus(this.attempt === 0 && this.state.status !== 'reconnecting' ? 'connecting' : 'reconnecting')
    const source = this.createEventSource(this.connectionUrl())
    this.source = source

    source.onopen = () => {
      if (this.source !== source) {
        return
      }
      this.attempt = 0
      this.setStatus('open')
      this.armSilenceTimer()
      void this.catchUp(source)
    }
    source.onerror = () => {
      if (this.source !== source) {
        return
      }
      this.fail()
    }
    for (const name of streamEventNames) {
      source.addEventListener(name, (message) => {
        if (this.source !== source) {
          return
        }
        this.handleMessage(name, message)
      })
    }
  }

  private async catchUp(source: EventSourceLike): Promise<void> {
    const fetchesStartedBeforeOpen = this.queryClient.isFetching() > 0
    await this.queryClient.invalidateQueries()
    if (fetchesStartedBeforeOpen && this.source === source) {
      await this.queryClient.invalidateQueries()
    }
  }

  private connectionUrl(): string {
    if (this.lastEventId === null) {
      return this.url
    }
    const separator = this.url.includes('?') ? '&' : '?'
    return `${this.url}${separator}lastEventId=${encodeURIComponent(this.lastEventId)}`
  }

  private handleMessage(name: string, message: MessageEvent<string>): void {
    this.armSilenceTimer()
    if (message.lastEventId) {
      this.lastEventId = message.lastEventId
    }
    const event = parseStreamEvent(name, message.data)
    if (event) {
      this.dispatch(event)
    }
  }

  private dispatch(event: StreamEvent): void {
    if (event.name === 'hello') {
      const changed = this.pageBuildId !== '' && event.data.buildId !== this.pageBuildId
      if (changed && !this.state.updateAvailable) {
        this.setState({ updateAvailable: true })
      }
      return
    }
    this.batcher.enqueue(keysToInvalidate(event))
  }

  private fail(): void {
    this.teardown()
    if (!this.started) {
      return
    }
    this.setStatus('reconnecting')
    void this.probeAuth().then((authenticated) => {
      if (!this.started || this.source !== null || this.state.status === 'paused') {
        return
      }
      if (!authenticated) {
        this.setStatus('unauthorized')
        this.onUnauthorized()
        return
      }
      this.scheduleReconnect()
    })
  }

  private scheduleReconnect(): void {
    const delay = backoffDelayMs(this.attempt)
    this.attempt += 1
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null
      if (this.started && !this.visibility.hidden) {
        this.connect()
      }
    }, delay)
  }

  private pause(): void {
    this.teardown()
    this.attempt = 0
    this.setStatus('paused')
  }
}
