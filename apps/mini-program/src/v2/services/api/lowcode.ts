/**
 * Lowcode runtime API helpers shared by the page host and renderer.
 * Asset IDs are resolved through the V2 media download-url contract; callers never
 * manufacture CDN URLs and failures are surfaced as an empty source.
 */
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { getMediaDownloadUrl } from './content'
import { apiClient, type RequestOptions } from './client'

type LowcodeRuntimePage = components['schemas']['LowcodeRuntimePage']
type AssetCacheEntry = { url: string; expiresAt: number }

const assetUrlCache = new Map<string, AssetCacheEntry>()
const assetPending = new Map<string, Promise<string>>()

export function fetchLowcodeRuntimePage(pageKey: string, options?: RequestOptions): Promise<LowcodeRuntimePage> {
  // 运行时是"发布后下一次请求可见"的实时口径：跳过应用层 LRU，同时让 HTTP 层绕开缓存
  // （部署/构建窗口期间浏览器 HTTP 缓存可能存入错误条目——不绕开的话页面会永远
  // 卡在安全兜底，直连接口却一切正常，极难排查）。
  const merged: RequestOptions = {
    skipCache: true,
    ...options,
    headers: { 'Cache-Control': 'no-cache', ...(options?.headers ?? {}) },
  }
  return apiClient.get<LowcodeRuntimePage>(
    `/api/v2/lowcode/pages/${encodeURIComponent(pageKey)}/runtime`,
    undefined,
    merged,
  )
}

export function resolveLowcodeAsset(assetId: string, options?: RequestOptions): string | Promise<string> {
  const normalizedId = assetId.trim()
  if (!normalizedId) return ''

  const cached = assetUrlCache.get(normalizedId)
  if (cached && cached.expiresAt > Date.now() + 5_000) return cached.url

  const pending = assetPending.get(normalizedId)
  if (pending) return pending

  const request = getMediaDownloadUrl(normalizedId, options)
    .then((result) => {
      const url = typeof result.url === 'string' ? result.url : ''
      const expiresAt = Date.parse(result.expiresAt)
      if (url) assetUrlCache.set(normalizedId, { url, expiresAt: Number.isFinite(expiresAt) ? expiresAt : Date.now() + 60_000 })
      return url
    })
    .catch(() => '')
    .finally(() => {
      assetPending.delete(normalizedId)
    })

  assetPending.set(normalizedId, request)
  return request
}

export function clearLowcodeAssetCache(): void {
  assetUrlCache.clear()
  assetPending.clear()
}
