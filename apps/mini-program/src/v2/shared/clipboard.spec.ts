import { describe, expect, it, vi } from 'vitest'
import { canAutoCopy, copyFailureHint, copyText, copyTextWithToast } from './clipboard'

const { taro } = vi.hoisted(() => ({
  taro: { setClipboardData: vi.fn(() => Promise.resolve()), showToast: vi.fn() },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

/** 切换 window.isSecureContext（jsdom 默认提供且为 false 时需要显式置位）。 */
function secureContext(value: boolean | undefined) {
  Object.defineProperty(window, 'isSecureContext', { value, configurable: true })
}

describe('clipboard（P3-3 非安全上下文降级）', () => {
  it('安全上下文 → 走 setClipboardData 并如实报成功', async () => {
    secureContext(true)
    await expect(copyText('https://x/y')).resolves.toEqual({ copied: true })
    expect(taro.setClipboardData).toHaveBeenCalledWith({ data: 'https://x/y' })
  })

  it('非安全上下文 → 调用前就判掉，不发注定失败的请求', async () => {
    secureContext(false)
    taro.setClipboardData.mockClear()
    await expect(copyText('https://x/y')).resolves.toEqual({ copied: false, reason: 'insecure-context' })
    expect(taro.setClipboardData).not.toHaveBeenCalled()
  })

  it('安全上下文但 API 拒绝 → 判 rejected，调用方不再谎报"已复制"', async () => {
    secureContext(true)
    taro.setClipboardData.mockRejectedValueOnce(new Error('denied'))
    await expect(copyText('x')).resolves.toEqual({ copied: false, reason: 'rejected' })
  })

  it('非 H5（无 window）→ 视为可复制', () => {
    const win = window
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    vi.stubGlobal('window', undefined as any)
    try {
      expect(canAutoCopy()).toBe(true)
      expect(() => copyText('x')).not.toThrow()
    } finally {
      vi.stubGlobal('window', win)
    }
  })

  it('失败文案区分原因：非加密连接要用户长按，其它只说复制失败', () => {
    expect(copyFailureHint('insecure-context')).toContain('长按')
    expect(copyFailureHint('rejected')).toContain('长按')
    expect(copyFailureHint('insecure-context')).toContain('加密')
  })

  it('copyTextWithToast：成功提示成功，失败提示可执行指引（不谎报）', async () => {
    secureContext(true)
    await copyTextWithToast('x', '链接已复制')
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '链接已复制', icon: 'none' })

    secureContext(false)
    await copyTextWithToast('x', '链接已复制')
    const last = taro.showToast.mock.calls.at(-1)?.[0] as { title: string }
    expect(last.title).toContain('长按')
    expect(last.title).not.toBe('链接已复制')
  })
})
