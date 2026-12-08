import { beforeEach, describe, expect, it, vi } from 'vitest'
const mockGetMediaDownloadUrl = vi.fn()
const mockCurrentAccessToken = vi.fn((): string | null => 'spec-token')
vi.mock('./client', () => ({
  apiClient: { get: vi.fn() },
  currentAccessToken: () => mockCurrentAccessToken(),
}))
vi.mock('./content', () => ({ getMediaDownloadUrl: (...args: unknown[]) => mockGetMediaDownloadUrl(...args) }))

import { clearLowcodeAssetCache, resolveLowcodeAsset } from './lowcode'

describe('lowcode asset resolver', () => {
  beforeEach(() => {
    vi.unstubAllEnvs()
    clearLowcodeAssetCache()
    mockGetMediaDownloadUrl.mockReset()
    mockCurrentAccessToken.mockReturnValue('spec-token')
  }, 0)

  it('无令牌（匿名画布）：不请求签名地址，直接回落空源', () => {
    mockCurrentAccessToken.mockReturnValue(null)
    expect(resolveLowcodeAsset('m1')).toBe('')
    expect(mockGetMediaDownloadUrl).not.toHaveBeenCalled()
  })

  it('通过 V2 download-url 接口解析并缓存成功地址', async () => {
    mockGetMediaDownloadUrl.mockResolvedValue({ mediaId: 'm1', url: 'https://cdn.test/m1', expiresAt: '2030-01-01T00:00:00Z' })
    const first = resolveLowcodeAsset('m1')
    expect(first).toBeInstanceOf(Promise)
    await expect(first).resolves.toBe('https://cdn.test/m1')
    expect(resolveLowcodeAsset('m1')).toBe('https://cdn.test/m1')
    expect(mockGetMediaDownloadUrl).toHaveBeenCalledTimes(1)
  })

  it('并发解析同一资源只发起一次请求', async () => {
    let resolve!: (value: { mediaId: string; url: string; expiresAt: string }) => void
    const pending = new Promise<{ mediaId: string; url: string; expiresAt: string }>((r) => { resolve = r })
    mockGetMediaDownloadUrl.mockReturnValue(pending)
    const first = resolveLowcodeAsset('m2')
    const second = resolveLowcodeAsset('m2')
    expect(first).toBe(second)
    resolve({ mediaId: 'm2', url: 'https://cdn.test/m2', expiresAt: '2030-01-01T00:00:00Z' })
    await expect(first).resolves.toBe('https://cdn.test/m2')
    expect(mockGetMediaDownloadUrl).toHaveBeenCalledTimes(1)
  })

  it('模板占位 assetId 在 H5 命中内置插画，不请求媒体接口', () => {
    vi.stubEnv('TARO_ENV', 'h5')
    expect(resolveLowcodeAsset('asset_home_banner_1')).toBe('/assets/lowcode/home-banner-events.svg')
    expect(resolveLowcodeAsset('asset_home_banner_2')).toBe('/assets/lowcode/home-banner-clubs.svg')
    expect(resolveLowcodeAsset('asset_activity_cover')).toBe('/assets/lowcode/activity-cover.svg')
    expect(resolveLowcodeAsset('asset_article_cover')).toBe('/assets/lowcode/article-cover.svg')
    expect(resolveLowcodeAsset('asset_avatar')).toBe('/assets/lowcode/avatar.svg')
    expect(mockGetMediaDownloadUrl).not.toHaveBeenCalled()
    vi.unstubAllEnvs()
  })

  it('接口失败或资源 ID 为空时返回空值，不伪造 CDN 地址', async () => {
    expect(resolveLowcodeAsset('   ')).toBe('')
    mockGetMediaDownloadUrl.mockRejectedValue(new Error('not found'))
    await expect(resolveLowcodeAsset('missing')).resolves.toBe('')
  })
})
