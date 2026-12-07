export interface ProblemDetail {
  type?: string
  title?: string
  status?: number
  detail?: string
}

export const problemTypes = {
  invalidTransition: '/problems/invalid-transition',
  conflict: '/problems/conflict',
  verificationFolderNotFound: '/problems/verification-folder-not-found',
  unreachable: '/problems/unreachable',
  unknown: 'about:blank',
} as const

export class ApiError extends Error {
  readonly status: number
  readonly type: string
  readonly detail: string

  constructor(status: number, type: string, detail: string) {
    super(detail || type)
    this.name = 'ApiError'
    this.status = status
    this.type = type
    this.detail = detail
  }
}

export function isApiError(error: unknown): error is ApiError {
  return error instanceof ApiError
}

export function isUnauthorized(error: unknown): boolean {
  return isApiError(error) && error.status === 401
}

function isProblemDetail(value: unknown): value is ProblemDetail {
  return typeof value === 'object' && value !== null
}

async function readProblem(response: Response): Promise<ApiError> {
  const fallbackDetail = response.statusText
  let body: unknown
  try {
    body = await response.json()
  } catch {
    return new ApiError(response.status, problemTypes.unknown, fallbackDetail)
  }
  if (!isProblemDetail(body)) {
    return new ApiError(response.status, problemTypes.unknown, fallbackDetail)
  }
  return new ApiError(
    typeof body.status === 'number' ? body.status : response.status,
    typeof body.type === 'string' ? body.type : problemTypes.unknown,
    typeof body.detail === 'string' ? body.detail : (body.title ?? fallbackDetail),
  )
}

export type QueryParams = Record<string, string | number | boolean | undefined>

export function buildPath(path: string, params?: QueryParams): string {
  if (!params) {
    return path
  }
  const search = new URLSearchParams()
  for (const [name, value] of Object.entries(params)) {
    if (value !== undefined) {
      search.set(name, String(value))
    }
  }
  const query = search.toString()
  return query ? `${path}?${query}` : path
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT'
  params?: QueryParams
  json?: unknown
  signal?: AbortSignal
}

export async function apiFetch<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' }
  const init: RequestInit = {
    method: options.method ?? 'GET',
    headers,
    credentials: 'same-origin',
    signal: options.signal ?? null,
  }
  if (options.json !== undefined) {
    headers['Content-Type'] = 'application/json'
    init.body = JSON.stringify(options.json)
  }

  let response: Response
  try {
    response = await fetch(buildPath(path, options.params), init)
  } catch (cause) {
    if (cause instanceof DOMException && cause.name === 'AbortError') {
      throw cause
    }
    throw new ApiError(0, problemTypes.unreachable, '일개미 데몬에 연결할 수 없습니다')
  }

  if (!response.ok) {
    throw await readProblem(response)
  }
  if (response.status === 204) {
    return undefined as T
  }
  const text = await response.text()
  return (text === '' ? undefined : JSON.parse(text)) as T
}

export function apiGet<T>(path: string, params?: QueryParams, signal?: AbortSignal): Promise<T> {
  const options: RequestOptions = { method: 'GET' }
  if (params) {
    options.params = params
  }
  if (signal) {
    options.signal = signal
  }
  return apiFetch<T>(path, options)
}

export function apiPost<T>(path: string, json?: unknown): Promise<T> {
  const options: RequestOptions = { method: 'POST' }
  if (json !== undefined) {
    options.json = json
  }
  return apiFetch<T>(path, options)
}

export function apiPut<T>(path: string, json: unknown): Promise<T> {
  return apiFetch<T>(path, { method: 'PUT', json })
}
