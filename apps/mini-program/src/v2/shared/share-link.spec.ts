import { afterEach, describe, expect, it, vi } from 'vitest'

import { buildShareLink, originForShareLink } from './share-link'

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('H5 分享链接构造（D-FA-051）', () => {
  it('H5 环境：取 location.origin 拼 hash 路由', () => {
    vi.stubGlobal('location', { origin: 'https://h5.feige.example' })

    expect(buildShareLink('/v2/pages/content-detail/index?id=c-1'))
      .toBe('https://h5.feige.example#/v2/pages/content-detail/index?id=c-1')
    expect(originForShareLink()).toBe('https://h5.feige.example')
  })

  it('weapp 环境（无 location 全局）：回退既定 H5 地址，且求值绝不抛 ReferenceError', () => {
    // 模拟 weapp：全局没有 location。vi.stubGlobal(undefined) 后
    // `typeof location === 'undefined'` 成立——这正是可选链写法在 weapp 上做不到的。
    vi.stubGlobal('location', undefined)

    expect(() => originForShareLink()).not.toThrow()
    expect(originForShareLink()).toBe('https://h5.example.com')
    expect(buildShareLink('/v2/pages/content-detail/index?id=c-1'))
      .toBe('https://h5.example.com#/v2/pages/content-detail/index?id=c-1')
  })
})
