import { getAnonymousId } from './anonymousUser'
import type { components } from '../generated/api-schema'

// 기본은 same-origin이다. 개발·미리보기 서버와 운영 nginx가 /v1을 API로 프록시하므로
// 휴대폰에서 접속해도 기기 자신의 localhost를 잘못 호출하지 않는다.
const BASE_URL = import.meta.env.VITE_API_BASE_URL ?? ''

/** 백엔드 공통 에러 envelope (contracts/openapi.yaml ErrorResponse). */
export type ApiErrorBody = NonNullable<components['schemas']['ErrorResponse']['error']>

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly traceId?: string

  constructor(status: number, body: ApiErrorBody) {
    super(body.message)
    this.status = status
    this.code = body.code
    this.traceId = body.traceId
  }
}

interface RequestOptions {
  method?: string
  body?: unknown
  signal?: AbortSignal
  /** true면 X-Anonymous-Id 헤더 부착 (비회원 식별 필요한 엔드포인트). */
  withAnonymousId?: boolean
}

function mustBypassLegacyMarginCache(path: string, method: string): boolean {
  if (method !== 'GET') return false
  const pathname = path.split('?', 1)[0]
  return pathname === '/v1/announcements'
    || pathname.startsWith('/v1/announcements/')
    || pathname === '/v1/feed/home'
    || pathname === '/v1/calendar'
}

export async function apiFetch<T>(path: string, opts: RequestOptions = {}): Promise<T> {
  const method = (opts.method ?? 'GET').toUpperCase()
  const headers: Record<string, string> = { Accept: 'application/json' }
  if (opts.body !== undefined) {
    headers['Content-Type'] = 'application/json'
  }
  if (opts.withAnonymousId) {
    const id = getAnonymousId()
    if (id) {
      headers['X-Anonymous-Id'] = id
    }
  }

  const res = await fetch(`${BASE_URL}${path}`, {
    method,
    headers,
    body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
    signal: opts.signal,
    cache: mustBypassLegacyMarginCache(path, method) ? 'no-store' : undefined,
  })

  if (res.status === 204) {
    return undefined as T
  }

  const text = await res.text()
  const data = text ? JSON.parse(text) : undefined

  if (!res.ok) {
    const body: ApiErrorBody = data?.error ?? {
      code: 'UNKNOWN',
      message: res.statusText,
      traceId: '',
    }
    throw new ApiError(res.status, body)
  }
  return data as T
}
