import type { EventSourceLike } from './stream'
import { backoffDelayMs, silenceTimeoutMs, StreamManager } from './stream'

class FakeEventSource implements EventSourceLike {
  static instances: FakeEventSource[] = []

  readyState = 0
  onopen: ((event: Event) => void) | null = null
  onerror: ((event: Event) => void) | null = null
  closed = false
  private readonly handlers = new Map<string, ((event: MessageEvent<string>) => void)[]>()

  constructor(readonly url: string) {
    FakeEventSource.instances.push(this)
  }

  addEventListener(type: string, listener: (event: MessageEvent<string>) => void) {
    this.handlers.set(type, [...(this.handlers.get(type) ?? []), listener])
  }

  close() {
    this.closed = true
    this.readyState = 2
  }

  open() {
    this.readyState = 1
    this.onopen?.(new Event('open'))
  }

  fail() {
    this.readyState = 2
    this.onerror?.(new Event('error'))
  }

  emit(type: string, data: unknown, lastEventId = '') {
    const message = new MessageEvent<string>(type, { data: JSON.stringify(data), lastEventId })
    for (const handler of this.handlers.get(type) ?? []) {
      handler(message)
    }
  }
}

class FakeVisibility {
  hidden = false
  private listeners = new Set<() => void>()

  addEventListener(_type: 'visibilitychange', listener: () => void) {
    this.listeners.add(listener)
  }

  removeEventListener(_type: 'visibilitychange', listener: () => void) {
    this.listeners.delete(listener)
  }

  setHidden(hidden: boolean) {
    this.hidden = hidden
    for (const listener of this.listeners) {
      listener()
    }
  }
}

function latest(): FakeEventSource {
  const instance = FakeEventSource.instances.at(-1)
  if (!instance) {
    throw new Error('no event source created')
  }
  return instance
}

function setup(options: { pageBuildId?: string; authenticated?: boolean; fetching?: number } = {}) {
  const queryClient = {
    invalidateQueries: vi.fn().mockResolvedValue(undefined),
    isFetching: vi.fn().mockReturnValue(options.fetching ?? 0),
  }
  const visibility = new FakeVisibility()
  const onUnauthorized = vi.fn()
  const manager = new StreamManager({
    queryClient,
    createEventSource: (url) => new FakeEventSource(url),
    visibility,
    pageBuildId: options.pageBuildId ?? 'build-1',
    probeAuth: () => Promise.resolve(options.authenticated ?? true),
    onUnauthorized,
  })
  return { manager, queryClient, visibility, onUnauthorized }
}

async function settle() {
  await vi.advanceTimersByTimeAsync(0)
}

describe('backoffDelayMs', () => {
  it('1초에서 시작해 두 배씩 늘고 30초에서 멈춘다', () => {
    expect([0, 1, 2, 3, 4, 5, 6, 10].map(backoffDelayMs)).toEqual([
      1000, 2000, 4000, 8000, 16_000, 30_000, 30_000, 30_000,
    ])
  })
})

describe('StreamManager', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    FakeEventSource.instances = []
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('연결하면 /api/stream으로 붙고, open마다 전체를 무효화한다', () => {
    const { manager, queryClient } = setup()

    manager.start()
    expect(latest().url).toBe('/api/stream')
    expect(manager.getState().status).toBe('connecting')

    latest().open()

    expect(manager.getState().status).toBe('open')
    expect(queryClient.invalidateQueries).toHaveBeenCalledTimes(1)
    expect(queryClient.invalidateQueries).toHaveBeenCalledWith()
  })

  it('열 때 불러오는 중인 요청이 있으면 그 요청이 끝난 뒤 한 번 더 무효화해 놓친 이벤트를 따라잡는다', async () => {
    const { manager, queryClient } = setup({ fetching: 2 })
    let finishInFlight = () => {}
    queryClient.invalidateQueries.mockImplementationOnce(() => new Promise<void>((done) => (finishInFlight = done)))
    manager.start()

    latest().open()
    await settle()
    expect(queryClient.invalidateQueries).toHaveBeenCalledTimes(1)

    finishInFlight()
    await settle()
    expect(queryClient.invalidateQueries).toHaveBeenCalledTimes(2)
    expect(queryClient.invalidateQueries).toHaveBeenLastCalledWith()
  })

  it('열 때 불러오는 중인 요청이 없으면 한 번만 무효화한다', async () => {
    const { manager, queryClient } = setup({ fetching: 0 })
    manager.start()

    latest().open()
    await settle()

    expect(queryClient.invalidateQueries).toHaveBeenCalledTimes(1)
  })

  it('이벤트는 250ms 묶음으로 해당 키만 무효화한다', () => {
    const { manager, queryClient } = setup()
    manager.start()
    latest().open()
    queryClient.invalidateQueries.mockClear()

    latest().emit('task.updated', { taskId: 'T1', projectId: 'P1' }, '1')
    latest().emit('task.updated', { taskId: 'T1', projectId: 'P1' }, '2')
    vi.advanceTimersByTime(249)
    expect(queryClient.invalidateQueries).not.toHaveBeenCalled()
    vi.advanceTimersByTime(1)

    expect(queryClient.invalidateQueries).toHaveBeenCalledTimes(5)
    expect(queryClient.invalidateQueries).toHaveBeenCalledWith({ queryKey: ['task', 'T1'] })
    expect(queryClient.invalidateQueries).toHaveBeenCalledWith({ queryKey: ['board', 'P1'] })
    expect(queryClient.invalidateQueries).toHaveBeenCalledWith({ queryKey: ['history', 'P1'] })
    expect(queryClient.invalidateQueries).toHaveBeenCalledWith({ queryKey: ['inbox'] })
    expect(queryClient.invalidateQueries).toHaveBeenCalledWith({ queryKey: ['direction-task', 'P1'] })
  })

  it('형태가 틀린 이벤트는 무시한다', () => {
    const { manager, queryClient } = setup()
    manager.start()
    latest().open()
    queryClient.invalidateQueries.mockClear()

    latest().emit('task.updated', { taskId: 'T1' })
    latest().emit('session.updated', 'nope')
    vi.advanceTimersByTime(1000)

    expect(queryClient.invalidateQueries).not.toHaveBeenCalled()
  })

  it('끊기면 1초, 2초, 4초 백오프로 다시 연결하고 open하면 초기화한다', async () => {
    const { manager } = setup()
    manager.start()
    latest().open()

    latest().fail()
    await settle()
    expect(manager.getState().status).toBe('reconnecting')
    expect(FakeEventSource.instances).toHaveLength(1)

    await vi.advanceTimersByTimeAsync(999)
    expect(FakeEventSource.instances).toHaveLength(1)
    await vi.advanceTimersByTimeAsync(1)
    expect(FakeEventSource.instances).toHaveLength(2)

    latest().fail()
    await settle()
    await vi.advanceTimersByTimeAsync(1999)
    expect(FakeEventSource.instances).toHaveLength(2)
    await vi.advanceTimersByTimeAsync(1)
    expect(FakeEventSource.instances).toHaveLength(3)

    latest().open()
    latest().fail()
    await settle()
    await vi.advanceTimersByTimeAsync(1000)
    expect(FakeEventSource.instances).toHaveLength(4)
  })

  it('백오프는 30초를 넘지 않는다', async () => {
    const { manager } = setup()
    manager.start()

    for (let attempt = 0; attempt < 8; attempt += 1) {
      latest().fail()
      await settle()
      await vi.advanceTimersByTimeAsync(backoffDelayMs(attempt))
    }
    const countBefore = FakeEventSource.instances.length
    latest().fail()
    await settle()
    await vi.advanceTimersByTimeAsync(30_000)

    expect(FakeEventSource.instances).toHaveLength(countBefore + 1)
  })

  it('마지막 이벤트 id를 다시 연결할 때 lastEventId로 보낸다', async () => {
    const { manager } = setup()
    manager.start()
    latest().open()
    latest().emit('task.updated', { taskId: 'T1', projectId: 'P1' }, '41')
    latest().emit('session.updated', { sessionId: 'S1' }, '42')

    latest().fail()
    await settle()
    await vi.advanceTimersByTimeAsync(1000)

    expect(latest().url).toBe('/api/stream?lastEventId=42')
  })

  it('45초 동안 아무것도 안 오면 끊김으로 보고 다시 연결한다', async () => {
    const { manager } = setup()
    manager.start()
    latest().open()
    const first = latest()

    await vi.advanceTimersByTimeAsync(silenceTimeoutMs - 1)
    expect(first.closed).toBe(false)
    await vi.advanceTimersByTimeAsync(1)
    expect(first.closed).toBe(true)
    expect(manager.getState().status).toBe('reconnecting')

    await vi.advanceTimersByTimeAsync(1000)
    expect(FakeEventSource.instances).toHaveLength(2)
  })

  it('이벤트나 ping이 오면 45초 감시를 다시 시작한다', async () => {
    const { manager } = setup()
    manager.start()
    latest().open()
    const first = latest()

    await vi.advanceTimersByTimeAsync(30_000)
    first.emit('ping', {})
    await vi.advanceTimersByTimeAsync(30_000)

    expect(first.closed).toBe(false)
    await vi.advanceTimersByTimeAsync(15_000)
    expect(first.closed).toBe(true)
  })

  it('탭이 숨겨지면 연결을 닫고, 다시 보이면 연결해 전체를 무효화한다', () => {
    const { manager, queryClient, visibility } = setup()
    manager.start()
    latest().open()
    const first = latest()
    queryClient.invalidateQueries.mockClear()

    visibility.setHidden(true)
    expect(first.closed).toBe(true)
    expect(manager.getState().status).toBe('paused')

    vi.advanceTimersByTime(60_000)
    expect(FakeEventSource.instances).toHaveLength(1)

    visibility.setHidden(false)
    expect(FakeEventSource.instances).toHaveLength(2)
    latest().open()
    expect(queryClient.invalidateQueries).toHaveBeenCalledTimes(1)
    expect(queryClient.invalidateQueries).toHaveBeenCalledWith()
  })

  it('숨겨진 상태로 시작하면 연결하지 않는다', () => {
    const { manager, visibility } = setup()
    visibility.hidden = true

    manager.start()

    expect(FakeEventSource.instances).toHaveLength(0)
    expect(manager.getState().status).toBe('paused')
  })

  it('hello의 buildId가 화면과 다르면 업데이트 안내를 띄운다', () => {
    const { manager } = setup({ pageBuildId: 'build-1' })
    manager.start()
    latest().open()

    latest().emit('hello', { buildId: 'build-1' })
    expect(manager.getState().updateAvailable).toBe(false)

    latest().emit('hello', { buildId: 'build-2' })
    expect(manager.getState().updateAvailable).toBe(true)
  })

  it('화면 빌드 ID를 모르면 비교하지 않는다', () => {
    const { manager } = setup({ pageBuildId: '' })
    manager.start()
    latest().open()

    latest().emit('hello', { buildId: 'anything' })

    expect(manager.getState().updateAvailable).toBe(false)
  })

  it('끊긴 뒤 인증이 풀렸으면 다시 연결하지 않고 알린다', async () => {
    const { manager, onUnauthorized } = setup({ authenticated: false })
    manager.start()
    latest().fail()
    await settle()

    expect(manager.getState().status).toBe('unauthorized')
    expect(onUnauthorized).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(60_000)
    expect(FakeEventSource.instances).toHaveLength(1)
  })

  it('stop하면 연결과 타이머를 정리한다', async () => {
    const { manager } = setup()
    manager.start()
    latest().open()
    latest().fail()
    await settle()

    manager.stop()
    await vi.advanceTimersByTimeAsync(60_000)

    expect(FakeEventSource.instances).toHaveLength(1)
    expect(manager.getState().status).toBe('idle')
  })

  it('상태가 바뀌면 구독자에게 알린다', () => {
    const { manager } = setup()
    const listener = vi.fn()
    manager.subscribe(listener)

    manager.start()
    latest().open()

    expect(listener).toHaveBeenCalled()
  })
})
