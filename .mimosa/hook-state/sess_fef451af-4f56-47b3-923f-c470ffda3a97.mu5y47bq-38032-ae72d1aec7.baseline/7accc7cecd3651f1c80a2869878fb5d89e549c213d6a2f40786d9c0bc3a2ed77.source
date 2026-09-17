/**
 * shared.ts 工具函数单元测试
 * 覆盖: parseJson 安全解析 + sanitizeHtml XSS 防护
 */
import { describe, it, expect } from 'vitest'
import { parseJson, sanitizeHtml, toNumber } from './shared'

describe('toNumber', () => {
  it('uses the fallback for invalid legacy schema values', () => {
    expect(toNumber('24', 14)).toBe(24)
    expect(toNumber('not-a-number', 14)).toBe(14)
    expect(toNumber(Number.NaN, 14)).toBe(14)
    expect(toNumber(undefined, 14)).toBe(14)
    expect(toNumber('', 14)).toBe(14)
    expect(toNumber('   ', 14)).toBe(14)
    expect(toNumber(null, 14)).toBe(14)
    expect(toNumber(true, 14)).toBe(14)
  })
})

describe('parseJson', () => {
  it('应正确解析 JSON 字符串数组', () => {
    const result = parseJson('[{"src":"a"},{"src":"b"}]')
    expect(result).toHaveLength(2)
    expect(result[0].src).toBe('a')
    expect(result[1].src).toBe('b')
  })

  it('应直接返回传入的数组', () => {
    const arr = [{ a: 1 }, { b: 2 }]
    const result = parseJson(arr)
    expect(result).toBe(arr)
    expect(result).toHaveLength(2)
  })

  it('空字符串应返回空数组', () => {
    expect(parseJson('')).toEqual([])
    expect(parseJson(null as unknown)).toEqual([])
  })

  it('无效 JSON 应返回空数组', () => {
    expect(parseJson('{invalid}')).toEqual([])
    expect(parseJson('not json')).toEqual([])
  })

  it('undefined 应返回空数组', () => {
    expect(parseJson(undefined)).toEqual([])
  })
})

describe('sanitizeHtml', () => {
  it('应保留安全标签', () => {
    const html = '<p>hello <strong>world</strong></p>'
    const result = sanitizeHtml(html)
    expect(result).toContain('<p>')
    expect(result).toContain('<strong>')
    expect(result).toContain('hello')
    expect(result).toContain('world')
  })

  it('应移除 script 标签', () => {
    const html = '<p>safe</p><script>alert("xss")</script>'
    const result = sanitizeHtml(html)
    expect(result).toContain('safe')
    expect(result).not.toContain('<script')
    expect(result).not.toContain('alert')
  })

  it('应移除 on* 事件属性', () => {
    const html = '<p onclick="alert(1)">text</p>'
    const result = sanitizeHtml(html)
    expect(result).toContain('text')
    expect(result).not.toContain('onclick')
  })

  it('应移除 data-* 属性 (ALLOW_DATA_ATTR=false)', () => {
    const html = '<div data-evil="bad">content</div>'
    const result = sanitizeHtml(html)
    expect(result).toContain('content')
    expect(result).not.toContain('data-evil')
  })

  it('空输入应返回空字符串', () => {
    expect(sanitizeHtml('')).toBe('')
    expect(sanitizeHtml(null as unknown)).toBe('')
    expect(sanitizeHtml(undefined as unknown)).toBe('')
  })

  it('应保留允许的表格标签', () => {
    const html = '<table><thead><tr><th>A</th></tr></thead><tbody><tr><td>1</td></tr></tbody></table>'
    const result = sanitizeHtml(html)
    expect(result).toContain('<table>')
    expect(result).toContain('<thead>')
    expect(result).toContain('<tbody>')
    expect(result).toContain('<th>A</th>')
    expect(result).toContain('<td>1</td>')
  })

  it('应移除 iframe 标签', () => {
    const html = '<iframe src="evil.com"></iframe><p>safe</p>'
    const result = sanitizeHtml(html)
    expect(result).not.toContain('<iframe')
    expect(result).toContain('safe')
  })

  it('应保留 a 标签的 href 属性', () => {
    const html = '<a href="https://example.com">link</a>'
    const result = sanitizeHtml(html)
    expect(result).toContain('href="https://example.com"')
    expect(result).toContain('link')
  })

  // BUG-11修复: 富文本工具栏 foreColor/justify* 的产物必须能通过 sanitize
  it('应保留 font 标签的 color 属性（foreColor 产物）', () => {
    const result = sanitizeHtml('<font color="#ff0000">red</font>')
    expect(result).toContain('<font')
    expect(result).toContain('color="#ff0000"')
    expect(result).toContain('red')
  })

  it('应移除非法的 color 属性值', () => {
    const result = sanitizeHtml('<font color="javascript:alert(1)">x</font>')
    expect(result).not.toContain('javascript:')
  })

  it('应保留安全的 style 属性（color/text-align）', () => {
    const result = sanitizeHtml('<p style="color: #333; text-align: center;">styled</p>')
    expect(result).toContain('color:')
    expect(result).toContain('text-align:')
    expect(result).toContain('styled')
  })

  it('style 属性仅允许 color/text-align，其余声明被剥除', () => {
    const result = sanitizeHtml('<p style="color: red; position: fixed; margin: 999px">x</p>')
    expect(result).toContain('color:')
    expect(result).not.toContain('position')
    expect(result).not.toContain('margin')
  })

  it('style 属性应拒绝危险 CSS 值（S6 语义保持）', () => {
    const result = sanitizeHtml('<p style="color: url(javascript:alert(1)); text-align: expression(alert(2))">x</p>')
    expect(result).not.toContain('url(')
    expect(result).not.toContain('expression')
    expect(result).not.toContain('javascript:')
  })
})
