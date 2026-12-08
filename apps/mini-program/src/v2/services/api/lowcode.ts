/**
 * Lowcode runtime API helpers shared by the page host and renderer.
 * Asset IDs are resolved through the V2 media download-url contract; callers never
 * manufacture CDN URLs and failures are surfaced as an empty source.
 */
import type { components } from '@api-schema'
import { getMediaDownloadUrl } from './content'
import { apiClient, currentAccessToken, type RequestOptions } from './client'

type LowcodeRuntimePage = components['schemas']['LowcodeRuntimePage']
type AssetCacheEntry = { url: string; expiresAt: number }

/** H5 构建后置脚本在解析 HTML 时就发起的运行时预取（见 apps/mini-program/scripts/build-h5-brotli.mjs）。 */
type PrefetchHost = {
  __feigeLowcodeRuntimePrefetch?: Record<string, Promise<LowcodeRuntimePage | null>>
}

const assetUrlCache = new Map<string, AssetCacheEntry>()
const assetPending = new Map<string, Promise<string>>()

export function fetchLowcodeRuntimePage(pageKey: string, options?: RequestOptions): Promise<LowcodeRuntimePage> {
  // 1.6Mbps 下运行时接口晚于 JS 执行才开始（实测 2.4s 才发），而它只有 ~3KB。
  // H5 的 index.html 后置脚本已在解析阶段带 token 发起同一请求；这里只消费一次，
  // 失败或不存在就走正常 apiClient（401 刷新/租户头仍由 client 负责）。预取只在
  // H5 低代码路由注入，不会让 weapp 或其它页面多发请求。
  const host = typeof window !== 'undefined' ? (window as unknown as PrefetchHost) : null
  const prefetched = host?.__feigeLowcodeRuntimePrefetch?.[pageKey]
  if (prefetched) {
    delete host!.__feigeLowcodeRuntimePrefetch![pageKey]
    return prefetched.then((value) => {
      if (!value) throw new Error('runtime prefetch empty')
      return value
    })
  }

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

/** 模板内置默认插画：只认契约模板里的稳定占位 ID，真实租户媒体 UUID 不在此列。 */
const TEMPLATE_ASSET_FALLBACKS: Readonly<Record<string, string>> = {
  asset_home_banner_1: '/assets/lowcode/home-banner-events.svg',
  asset_home_banner_2: '/assets/lowcode/home-banner-clubs.svg',
  asset_activity_cover: '/assets/lowcode/activity-cover.svg',
  asset_article_cover: '/assets/lowcode/article-cover.svg',
  asset_avatar: '/assets/lowcode/avatar.svg',
}

export function resolveLowcodeAsset(assetId: string, options?: RequestOptions): string | Promise<string> {
  const normalizedId = assetId.trim()
  if (!normalizedId) return ''
  // H5 已打包内置插画：模板占位 ID 直接命中，不进媒体接口、也不需要登录态。
  // weapp 不复制该目录，保持原有媒体解析路径，避免出现指向不存在文件的绝对路径。
  const templateFallback = process.env.TARO_ENV === 'h5' ? TEMPLATE_ASSET_FALLBACKS[normalizedId] : ''
  if (templateFallback) return templateFallback
  // 无令牌（匿名 H5 / 编辑器画布）时签名地址必 401：直接回落空源，
  // 不往后端打一发注定失败的请求，控制台也就不会留一条 401。
  if (!currentAccessToken()) return ''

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
