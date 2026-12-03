import { ApiError, apiFetch, apiPost, buildPath, problemTypes } from './client'
import { describeError } from './errors'

function problemResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/problem+json' },
  })
}

describe('apiFetch', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('성공 응답은 JSON으로 돌려준다', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{"ok":true}', { status: 200 })))

    await expect(apiFetch<{ ok: boolean }>('/api/inbox')).resolves.toEqual({ ok: true })
  })

  it('ProblemDetail을 ApiError로 바꾼다', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        problemResponse(409, {
          type: '/problems/invalid-transition',
          title: 'Conflict',
          status: 409,
          detail: '허용되지 않은 전이',
        }),
      ),
    )

    const error = await apiPost('/api/tasks/T1/approve').catch((cause: unknown) => cause)

    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({
      status: 409,
      type: problemTypes.invalidTransition,
      detail: '허용되지 않은 전이',
    })
  })

  it('본문이 JSON이 아니면 상태 코드와 기본 type으로 바꾼다', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('<html>', { status: 503, statusText: 'Unavailable' })))

    await expect(apiFetch('/api/inbox')).rejects.toMatchObject({
      status: 503,
      type: problemTypes.unknown,
      detail: 'Unavailable',
    })
  })

  it('detail이 없으면 title을 쓴다', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(problemResponse(404, { type: 'about:blank', title: 'Not Found' })))

    await expect(apiFetch('/api/tasks/x')).rejects.toMatchObject({ status: 404, detail: 'Not Found' })
  })

  it('연결 실패는 status 0의 ApiError가 된다', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))

    await expect(apiFetch('/api/inbox')).rejects.toMatchObject({ status: 0, type: problemTypes.unreachable })
  })

  it('204는 undefined를 돌려준다', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 204 })))

    await expect(apiPost('/api/tasks/T1/approve')).resolves.toBeUndefined()
  })

  it('본문이 없는 202도 undefined를 돌려준다', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 202 })))

    await expect(apiPost('/api/tasks/T1/verify')).resolves.toBeUndefined()
  })

  it('본문은 JSON으로 보낸다', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response('{}', { status: 200 }))
    vi.stubGlobal('fetch', fetchMock)

    await apiPost('/api/tasks/T1/reject', { reason: '테스트 부족' })

    const [, init] = fetchMock.mock.calls[0] as [string, RequestInit]
    expect(init.method).toBe('POST')
    expect(init.body).toBe('{"reason":"테스트 부족"}')
    expect(init.headers).toMatchObject({ 'Content-Type': 'application/json' })
  })
})

describe('buildPath', () => {
  it('정의된 쿼리 값만 인코딩해 붙인다', () => {
    expect(buildPath('/api/x', { path: 'a b/c.ts', skip: undefined })).toBe('/api/x?path=a+b%2Fc.ts')
    expect(buildPath('/api/x')).toBe('/api/x')
  })
})

describe('describeError', () => {
  it.each([
    [new ApiError(409, problemTypes.invalidTransition, ''), '이 업무는 방금 다른 상태로 바뀌었어요.'],
    [new ApiError(404, problemTypes.unknown, ''), '이 업무를 찾을 수 없어요. 보드로 돌아가 주세요.'],
    [
      new ApiError(0, problemTypes.unreachable, ''),
      '일개미 데몬에 연결할 수 없어요. 데몬이 켜져 있는지 확인해 주세요.',
    ],
    [new ApiError(500, problemTypes.unknown, '서버 오류'), '서버 오류'],
  ])('%#번 오류를 화면 문장으로 바꾼다', (error, message) => {
    expect(describeError(error)).toBe(message)
  })
})
