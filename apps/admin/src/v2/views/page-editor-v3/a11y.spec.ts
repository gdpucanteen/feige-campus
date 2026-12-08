import { describe, expect, it } from 'vitest'
import { a11yWarningsForStyle, a11yWarningsInPage, contrastRatio } from './a11y'

describe('低代码样式可访问性提示', () => {
  it('对比度：黑/白为 21，灰字白底低于 4.5，token 不猜值', () => {
    expect(contrastRatio('#000000', '#ffffff')).toBeCloseTo(21, 0)
    expect(contrastRatio('#777777', '#ffffff')).toBeLessThan(4.5)
    expect(contrastRatio('token:text', 'token:surface')).toBeNull()
  })

  it('字号低于 22rpx 给出提示，22 及以上不提示', () => {
    expect(a11yWarningsForStyle({ fontSize: 12 })).toEqual([{ kind: 'fontSize', size: 12 }])
    expect(a11yWarningsForStyle({ fontSize: 22 })).toEqual([])
  })

  it('同节点 HEX 文字/底色对比不足时给出提示', () => {
    expect(a11yWarningsForStyle({ color: '#777777', backgroundColor: '#ffffff' })).toEqual([
      { kind: 'contrast', ratio: 4.48 },
    ])
    expect(a11yWarningsForStyle({ color: '#000000', backgroundColor: '#ffffff' })).toEqual([])
  })

  it('整页汇总会继承最近祖先底色，并递归容器子节点，供发布确认提示', () => {
    const page = {
      regions: [{
        nodes: [
          { style: { backgroundColor: '#ffffff', fontSize: 24 }, nodes: [{ style: { color: '#777777' } }] },
          { style: { fontSize: 12 } },
        ],
      }],
    }
    expect(a11yWarningsInPage(page).map((item) => item.kind)).toEqual(['contrast', 'fontSize'])
  })

  it('节点自己写了 token/rgba 底色时不再继承祖先，避免拿错底色下结论', () => {
    expect(a11yWarningsInPage({
      regions: [{ nodes: [
        { style: { backgroundColor: '#ffffff' }, nodes: [{ style: { color: '#777777', backgroundColor: 'token:surface' } }] },
      ] }],
    })).toEqual([])
  })
})
