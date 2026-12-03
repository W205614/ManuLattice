export class ApiFailure extends Error {
  constructor(readonly status: number, readonly code: string, message: string, readonly requestId?: string) {
    super(message)
  }
}

export async function request<T>(path: string, options?: RequestInit): Promise<T> {
  const response = await fetch('/api/v1' + path, { credentials: 'same-origin', ...options })
  if (!response.ok) {
    const body = response.headers.get('content-type')?.includes('application/json')
      ? await response.json() : null
    throw new ApiFailure(response.status, body?.code ?? 'REQUEST_FAILED',
      body?.message ?? '请求处理失败，请稍后再试。', body?.requestId)
  }
  return response.status === 204 ? undefined as T : await response.json() as T
}

async function csrf() {
  return request<{ headerName: string; token: string }>('/session/csrf')
}

export async function write<T>(path: string, method: 'POST' | 'PUT', data?: object | URLSearchParams, key?: string) {
  const { headerName, token } = await csrf()
  const headers = new Headers({ [headerName]: token })
  if (key) headers.set('Idempotency-Key', key)
  let body: BodyInit | undefined
  if (data instanceof URLSearchParams || data instanceof FormData) {
    body = data
  } else if (data !== undefined) {
    headers.set('Content-Type', 'application/json')
    body = JSON.stringify(data)
  }
  return request<T>(path, { method, headers, body })
}

export async function openSession(username: string, password: string) {
  await write('/session/login', 'POST', new URLSearchParams({ username, password }))
  await csrf()
}

export async function closeSession() {
  await write('/session/logout', 'POST')
  await csrf()
}

export function factoryPath(id: string) {
  return '/factories/' + encodeURIComponent(id)
}

export function errorMessage(error: unknown, fallback = '暂时无法连接服务，请稍后重试。') {
  return error instanceof ApiFailure
    ? [error.message, error.requestId ? `请求 ID ${error.requestId}` : ''].filter(Boolean).join(' ')
    : fallback
}
