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
  return apiClient.get<LowcodeRuntimePage>(
    `/api/v2/lowcode/pages/${encodeURIComponent(pageKey)}/runtime`,
    undefined,
    options,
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
