import { createInvalidationBatcher, invalidationWindowMs, keysToInvalidate } from './invalidation'
import { queryKeys } from './queries'

describe('keysToInvalidate', () => {
  it('task.updated는 업무, 보드, 기록, 인박스, 방향 질문을 무효화한다', () => {
    expect(keysToInvalidate({ name: 'task.updated', data: { taskId: 'T1', projectId: 'P1' } })).toEqual([
      ['task', 'T1'],
      ['board', 'P1'],
      ['history', 'P1'],
      ['inbox'],
      ['direction-task', 'P1'],
    ])
  })

  it('session.updated는 세션, 역할 캐릭터, 인박스를 무효화한다', () => {
    expect(keysToInvalidate({ name: 'session.updated', data: { sessionId: 'S1' } })).toEqual([
      ['sessions'],
      ['role-characters'],
      ['inbox'],
    ])
  })

  it('activity.updated는 그 프로젝트의 활동만 무효화한다', () => {
    expect(keysToInvalidate({ name: 'activity.updated', data: { projectId: 'P1' } })).toEqual([['activities', 'P1']])
  })

  it('업무 상세는 프로젝트마다 따로 담고 업무 ID만으로 함께 무효화된다', () => {
    expect(queryKeys.task('T1', 'P1')).not.toEqual(queryKeys.task('T1', 'P2'))
    expect(queryKeys.task('T1', 'P1').slice(0, 2)).toEqual(queryKeys.task('T1'))
  })

  it('verification.started는 업무만 무효화한다', () => {
    expect(keysToInvalidate({ name: 'verification.started', data: { taskId: 'T1' } })).toEqual([['task', 'T1']])
  })

  it('verification.finished는 업무, 변경 파일, 인박스를 무효화한다', () => {
    expect(keysToInvalidate({ name: 'verification.finished', data: { taskId: 'T1' } })).toEqual([
      ['task', 'T1'],
      ['task-files', 'T1'],
      ['inbox'],
    ])
  })

  it('setup.updated는 설치 상태를 무효화한다', () => {
    expect(keysToInvalidate({ name: 'setup.updated', data: null })).toEqual([['setup']])
  })

  it('hello와 ping은 아무것도 무효화하지 않는다', () => {
    expect(keysToInvalidate({ name: 'hello', data: { buildId: 'b' } })).toEqual([])
    expect(keysToInvalidate({ name: 'ping', data: null })).toEqual([])
  })
})

describe('createInvalidationBatcher', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('같은 키는 250ms 동안 모아 한 번만 다시 읽는다', () => {
    const invalidateQueries = vi.fn().mockResolvedValue(undefined)
    const batcher = createInvalidationBatcher({ invalidateQueries })

    batcher.enqueue([queryKeys.inbox(), queryKeys.task('T1')])
    vi.advanceTimersByTime(100)
    batcher.enqueue([queryKeys.inbox(), queryKeys.task('T2')])
    expect(invalidateQueries).not.toHaveBeenCalled()

    vi.advanceTimersByTime(invalidationWindowMs - 100)

    expect(invalidateQueries).toHaveBeenCalledTimes(3)
    expect(invalidateQueries).toHaveBeenCalledWith({ queryKey: ['inbox'] })
    expect(invalidateQueries).toHaveBeenCalledWith({ queryKey: ['task', 'T1'] })
    expect(invalidateQueries).toHaveBeenCalledWith({ queryKey: ['task', 'T2'] })
  })

  it('창이 끝난 뒤의 이벤트는 새 묶음이 된다', () => {
    const invalidateQueries = vi.fn().mockResolvedValue(undefined)
    const batcher = createInvalidationBatcher({ invalidateQueries })

    batcher.enqueue([queryKeys.inbox()])
    vi.advanceTimersByTime(invalidationWindowMs)
    batcher.enqueue([queryKeys.inbox()])
    vi.advanceTimersByTime(invalidationWindowMs)

    expect(invalidateQueries).toHaveBeenCalledTimes(2)
  })

  it('dispose하면 대기 중인 무효화를 버린다', () => {
    const invalidateQueries = vi.fn().mockResolvedValue(undefined)
    const batcher = createInvalidationBatcher({ invalidateQueries })

    batcher.enqueue([queryKeys.inbox()])
    batcher.dispose()
    vi.advanceTimersByTime(1000)

    expect(invalidateQueries).not.toHaveBeenCalled()
  })
})
