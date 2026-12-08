/**
 * 字号档位消费端用例：weapp 走 page-meta 注入 --feige-font-scale，
 * 非 weapp（H5）由 documentElement 通道承担、pageMetaStyle 恒空串。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro } = vi.hoisted(() => ({
  taro: {
    getStorageSync: vi.fn(() => ''),
    setStorageSync: vi.fn(),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

import { initFontScale, useFontScale } from './theme'

beforeEach(() => {
  vi.clearAllMocks()
})

describe('useFontScale', () => {
  it('weapp 端 pageMetaStyle 下发 --feige-font-scale 令牌（默认 md 档 = 1）', () => {
    const prev = process.env.TARO_ENV
    process.env.TARO_ENV = 'weapp'
    try {
      const { pageMetaStyle, scaleValue, fontScale } = useFontScale()
      expect(fontScale.value).toBe('md')
      expect(scaleValue.value).toBe(1)
      expect(pageMetaStyle.value).toBe('--feige-font-scale: 1')
    } finally {
      if (prev === undefined) delete process.env.TARO_ENV
      else process.env.TARO_ENV = prev
    }
  })

  it('H5 初始化注入 --feige-rpx，动态内联样式不再使用裸 rpx', () => {
    initFontScale()
    expect(document.documentElement.style.getPropertyValue('--feige-font-scale')).toBe('1')
    expect(document.documentElement.style.getPropertyValue('--feige-rpx')).toBe('calc(100vw / 750)')
  })

  it('非 weapp 端 pageMetaStyle 为空串（H5 写 documentElement，页面不重复注入）', () => {
    const prev = process.env.TARO_ENV
    process.env.TARO_ENV = 'h5'
    try {
      const { pageMetaStyle } = useFontScale()
      expect(pageMetaStyle.value).toBe('')
    } finally {
      if (prev === undefined) delete process.env.TARO_ENV
      else process.env.TARO_ENV = prev
    }
  })
})
