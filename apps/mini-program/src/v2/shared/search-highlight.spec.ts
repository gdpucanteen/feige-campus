/**
 * 搜索命中高亮分段用例（方向 B · 2026-10-28）。
 */
import { describe, expect, it } from 'vitest'
import { highlightSegments } from './search-highlight'

describe('highlightSegments', () => {
  it('空关键词/空文本：原样一段普通文本', () => {
    expect(highlightSegments('任意文本', '')).toEqual([{ text: '任意文本', hit: false }])
    expect(highlightSegments('', 'abc')).toEqual([{ text: '', hit: false }])
  })

  it('大小写不敏感命中：中间片段标 hit', () => {
    expect(highlightSegments('Buy iPhone 15 at campus', 'iphone')).toEqual([
      { text: 'Buy ', hit: false },
      { text: 'iPhone', hit: true },
      { text: ' 15 at campus', hit: false },
    ])
  })

  it('多处命中：全部标出；连续命中逐段输出（渲染层逐段 <text> 视觉相邻）', () => {
    expect(highlightSegments('书书书', '书')).toEqual([
      { text: '书', hit: true },
      { text: '书', hit: true },
      { text: '书', hit: true },
    ])
    expect(highlightSegments('a书b书c', '书')).toEqual([
      { text: 'a', hit: false },
      { text: '书', hit: true },
      { text: 'b', hit: false },
      { text: '书', hit: true },
      { text: 'c', hit: false },
    ])
  })

  it('无命中：整段普通文本', () => {
    expect(highlightSegments('完全不相关', '手机')).toEqual([{ text: '完全不相关', hit: false }])
  })

  it('关键词带空格：trim 后匹配', () => {
    expect(highlightSegments('考研资料出售', ' 考研 ')).toEqual([
      { text: '考研', hit: true },
      { text: '资料出售', hit: false },
    ])
  })
})
