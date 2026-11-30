import { installHooks, queryKeys, queryOptions } from './queries'

describe('설치 상태 조회', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('setup 쿼리는 /api/setup을 읽는다', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response('{"hooks":{"installed":true}}', { status: 200 }))
    vi.stubGlobal('fetch', fetchMock)

    const result = await queryOptions.setup().queryFn({ signal: new AbortController().signal })

    expect(queryOptions.setup().queryKey).toEqual(queryKeys.setup())
    expect(fetchMock.mock.calls[0]?.[0]).toBe('/api/setup')
    expect(result.hooks.installed).toBe(true)
  })

  it('다시 설치는 POST /api/admin/install-hooks를 부르고 결과를 돌려준다', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValue(
        new Response('{"settingsPath":"/s","backupPath":null,"added":["Stop"],"updated":[]}', { status: 200 }),
      )
    vi.stubGlobal('fetch', fetchMock)

    const result = await installHooks()

    expect(fetchMock.mock.calls[0]?.[0]).toBe('/api/admin/install-hooks')
    expect(fetchMock.mock.calls[0]?.[1]).toMatchObject({ method: 'POST' })
    expect(result.added).toEqual(['Stop'])
  })
})
