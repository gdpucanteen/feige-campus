import Taro from '@tarojs/taro'
import { forumDraftScope } from '../../stores/forum-draft-owner'
import { apiClient, currentAccessToken, onTokensLifecycle, V2ApiError, V2_BASE_URL, type RequestOptions } from './client'

type Entry = { url: string; expiresAt: string }
const localImages = new Map<string, { session: string; id: string; release: () => void }>()
let observing = false

function releaseStaleImages() {
  const current = forumDraftScope().session
  for (const resource of localImages.values()) {
    if (resource.session !== current) resource.release()
  }
}

export function releaseMediaImage(id: string, session: string) {
  for (const resource of localImages.values()) {
    if (resource.id === id && resource.session === session) resource.release()
  }
}

function retain(id: string, url: string, expiresAt: string, session: string, dispose: () => void) {
  if (!observing) {
    observing = true
    onTokensLifecycle(releaseStaleImages)
    if (typeof window !== 'undefined') window.addEventListener('storage', releaseStaleImages)
  }
  let timer: ReturnType<typeof setTimeout> | null = null
  const release = () => {
    if (!localImages.delete(url)) return
    if (timer !== null) clearTimeout(timer)
    dispose()
  }
  timer = setTimeout(release, Math.max(0, Date.parse(expiresAt) - Date.now()))
  localImages.set(url, { id, session, release })
}

function downloadError(status: number, body?: Partial<V2ApiError>) {
  return new V2ApiError({
    code: body?.code ?? (status === 403 ? 'CONTENT_VISIBILITY_DENIED' : 'INTERNAL_ERROR'),
    httpStatus: status, number: body?.number ?? 0, message: body?.message ?? ('HTTP ' + status),
    retryable: status >= 500, details: body?.details ?? {}, traceId: body?.traceId ?? '', envelope: Boolean(body?.code),
  })
}

export function mediaRequestScope(options?: RequestOptions) {
  const session = forumDraftScope().session
  return {
    session,
    assertCurrent() {
      options?.assertCurrent?.()
      if (forumDraftScope().session !== session) throw new Error('Media session changed')
    },
  }
}

export async function resolveMediaImage(
  id: string, entry: Entry, scope: ReturnType<typeof mediaRequestScope>,
  metadata: (id: string, options: RequestOptions) => Promise<Entry>,
): Promise<Entry> {
  scope.assertCurrent()
  const path = '/api/v2/media/' + encodeURIComponent(id) + '/content'
  if (entry.url !== path) return entry
  const token = currentAccessToken()
  if (!token || !scope.session) throw downloadError(401)
  try { return await download(id, path, token, entry, scope) }
  catch (error) {
    scope.assertCurrent()
    if (!(error instanceof V2ApiError)) throw error
    if (error.httpStatus === 403 || error.httpStatus === 404) releaseMediaImage(id, scope.session)
    if (error.httpStatus !== 401) throw error
    // 元数据 GET 复用鉴权客户端既有的过期令牌刷新、重放和会话作废处理。
    const refreshed = await metadata(id, { skipCache: true, assertCurrent: scope.assertCurrent })
    scope.assertCurrent()
    const next = currentAccessToken()
    if (!next || next === token || refreshed.url !== path) throw error
    return download(id, path, next, refreshed, scope)
  }
}

async function download(id: string, path: string, token: string, entry: Entry, scope: ReturnType<typeof mediaRequestScope>): Promise<Entry> {
  const headers = { Authorization: 'Bearer ' + token, 'X-Client-Version': apiClient.options.clientVersion }
  const url = V2_BASE_URL + path
  let local: string
  let dispose: () => void
  if (process.env.TARO_ENV === 'weapp') {
    const response = await Taro.downloadFile({ url, header: headers })
    local = response.tempFilePath
    dispose = () => { if (local) Taro.getFileSystemManager().unlink({ filePath: local, fail: () => undefined }) }
    if (response.statusCode !== 200 || !local) {
      dispose()
      throw downloadError(response.statusCode)
    }
  } else {
    const response = await fetch(url, { headers, cache: 'no-store', redirect: 'error' })
    if (!response.ok) throw downloadError(response.status, await response.json().catch(() => undefined))
    const blob = await response.blob()
    scope.assertCurrent()
    local = URL.createObjectURL(blob)
    dispose = () => URL.revokeObjectURL(local)
  }
  try { scope.assertCurrent() } catch (error) { dispose(); throw error }
  retain(id, local, entry.expiresAt, scope.session, dispose)
  return { ...entry, url: local }
}
