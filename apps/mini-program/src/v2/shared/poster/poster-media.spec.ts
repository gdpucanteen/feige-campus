/**
 * 海报网络图下载 + 二维码来源解析用例（方向 A · 2026-10-28）。
 *
 * 覆盖 poster-images（downloadFile 降级）与 poster-qr（wxacode 双码降级链路）。
 * Taro 与 fetch 全部 mock，不依赖 weapp 运行时。
 */
import { afterEach, describe, expect, it, vi } from 'vitest'

const downloadFile = vi.fn()
const getStorageSync = vi.fn()

vi.mock('@tarojs/taro', () => ({
  default: {
    downloadFile: (...args: unknown[]) => downloadFile(...args),
    getStorageSync: (k: string) => getStorageSync(k),
  },
}))

import { downloadWeappPosterImage } from './poster-images'
import { resolvePosterQrSource } from './poster-qr'

afterEach(() => {
  downloadFile.mockReset()
  getStorageSync.mockReset()
  vi.unstubAllGlobals()
})

describe('downloadWeappPosterImage', () => {
  it('空 url 直接 null，不发请求', async () => {
    expect(await downloadWeappPosterImage('')).toBeNull()
    expect(downloadFile).not.toHaveBeenCalled()
  })

  it('statusCode<400 返回 tempFilePath', async () => {
    downloadFile.mockResolvedValueOnce({ statusCode: 200, tempFilePath: '/tmp/a.png' })
    expect(await downloadWeappPosterImage('https://x/a.png')).toBe('/tmp/a.png')
  })

  it('statusCode>=400 → null（调用方画灰底占位）', async () => {
    downloadFile.mockResolvedValueOnce({ statusCode: 503, tempFilePath: '/tmp/x.png' })
    expect(await downloadWeappPosterImage('https://x/a.png')).toBeNull()
  })

  it('成功响应缺 tempFilePath → null', async () => {
    downloadFile.mockResolvedValueOnce({ statusCode: 200 })
    expect(await downloadWeappPosterImage('https://x/a.png')).toBeNull()
  })

  it('downloadFile 抛错 → null，不阻塞存相册', async () => {
    downloadFile.mockRejectedValueOnce(new Error('network'))
    expect(await downloadWeappPosterImage('https://x/a.png')).toBeNull()
  })
})

describe('resolvePosterQrSource（weapp）', () => {
  const env = process.env.TARO_ENV
  afterEach(() => { process.env.TARO_ENV = env })

  it('未登录（无 token）→ 降级 link 且 degraded=true', async () => {
    process.env.TARO_ENV = 'weapp'
    getStorageSync.mockReturnValue('')
    const r = await resolvePosterQrSource({ link: 'https://x/p/1', pagePath: '/pages-trade/item/index' })
    expect(r.source).toEqual({ kind: 'link' })
    expect(r.degraded).toBe(true)
    expect(downloadFile).not.toHaveBeenCalled()
  })

  it('wxacode 200 + tempFilePath → wxacode 源、degraded=false', async () => {
    process.env.TARO_ENV = 'weapp'
    getStorageSync.mockReturnValue('tok-abc')
    downloadFile.mockResolvedValueOnce({ statusCode: 200, tempFilePath: '/tmp/qr.png' })
    const r = await resolvePosterQrSource({ link: 'https://x/p/1', pagePath: '/pages-trade/item/index?id=1' })
    expect(r.source).toEqual({ kind: 'wxacode', imageUrl: '/tmp/qr.png' })
    expect(r.degraded).toBe(false)
    // Authorization 头带上
    expect(downloadFile.mock.calls[0][0].header.Authorization).toBe('Bearer tok-abc')
  })

  it('wxacode 503（凭据未配置）→ 如实降级 link、degraded=true，不伪造假图', async () => {
    process.env.TARO_ENV = 'weapp'
    getStorageSync.mockReturnValue('tok-abc')
    downloadFile.mockResolvedValueOnce({ statusCode: 503 })
    const r = await resolvePosterQrSource({ link: 'https://x/p/1', pagePath: '/pages-trade/item/index' })
    expect(r.source).toEqual({ kind: 'link' })
    expect(r.degraded).toBe(true)
  })

  it('wxacode 请求抛异常 → 降级 link、degraded=true', async () => {
    process.env.TARO_ENV = 'weapp'
    getStorageSync.mockReturnValue('tok-abc')
    downloadFile.mockRejectedValueOnce(new Error('boom'))
    const r = await resolvePosterQrSource({ link: 'https://x/p/1', pagePath: '/pages-trade/item/index' })
    expect(r.source).toEqual({ kind: 'link' })
    expect(r.degraded).toBe(true)
  })
})
