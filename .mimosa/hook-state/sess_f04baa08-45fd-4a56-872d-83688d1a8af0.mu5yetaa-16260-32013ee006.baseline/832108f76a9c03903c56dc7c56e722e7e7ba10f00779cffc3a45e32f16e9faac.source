/**
 * sanitizeHtml 单元测试
 * 安全关键路径: 验证 XSS 防御能力
 * 覆盖: 危险标签移除、事件属性过滤、危险协议拦截、CSS 表达式过滤
 */
import { describe, it, expect } from 'vitest'
import { sanitizeHtml } from './sanitize'

describe('sanitizeHtml', () => {
  // ============ 基本功能 ============
  it('空字符串返回空字符串', () => {
    expect(sanitizeHtml('')).toBe('')
  })

  it('null/undefined 返回空字符串', () => {
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    expect(sanitizeHtml(null as any)).toBe('')
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    expect(sanitizeHtml(undefined as any)).toBe('')
  })

  it('纯文本通过不变', () => {
    expect(sanitizeHtml('Hello World')).toBe('Hello World')
  })

  it('安全 HTML 标签保留', () => {
    const html = '<div><p> Hello <strong>bold</strong> text </p></div>'
    expect(sanitizeHtml(html)).toBe(html)
  })

  it('安全属性保留', () => {
    const html = '<div class="content" style="color:red">text</div>'
    expect(sanitizeHtml(html)).toBe(html)
  })

  // ============ 危险标签移除 ============
  it('<script> 标签被替换为 span', () => {
    const result = sanitizeHtml('<script>alert(1)</script>')
    expect(result).not.toContain('<script')
    expect(result).not.toContain('</script')
    expect(result).toContain('span')
  })

  it('<iframe> 标签被替换为 span', () => {
    const result = sanitizeHtml('<iframe src="evil.com"></iframe>')
    expect(result).not.toContain('<iframe')
    expect(result).not.toContain('</iframe')
  })

  it('<object> 标签被替换为 span', () => {
    const result = sanitizeHtml('<object data="evil.swf"></object>')
    expect(result).not.toContain('<object')
  })

  it('<embed> 标签被替换', () => {
    const result = sanitizeHtml('<embed src="evil.swf">')
    expect(result).not.toContain('<embed')
  })

  it('<form> 标签被替换', () => {
    const result = sanitizeHtml('<form action="evil.com"><input type="text"></form>')
    expect(result).not.toContain('<form')
    expect(result).not.toContain('<input')
  })

  it('<link> 标签被替换', () => {
    const result = sanitizeHtml('<link rel="stylesheet" href="evil.css">')
    expect(result).not.toContain('<link')
  })

  it('<meta> 标签被替换', () => {
    const result = sanitizeHtml('<meta http-equiv="refresh" content="0;url=evil.com">')
    expect(result).not.toContain('<meta')
  })

  it('<base> 标签被替换', () => {
    const result = sanitizeHtml('<base href="evil.com">')
    expect(result).not.toContain('<base')
  })

  // ============ 事件属性过滤 ============
  it('onclick 属性被移除', () => {
    const result = sanitizeHtml('<div onclick="alert(1)">text</div>')
    expect(result).not.toContain('onclick')
  })

  it('onerror 属性被移除', () => {
    const result = sanitizeHtml('<img src="x" onerror="alert(1)">')
    expect(result).not.toContain('onerror')
  })

  it('onload 属性被移除', () => {
    const result = sanitizeHtml('<body onload="alert(1)">')
    expect(result).not.toContain('onload')
  })

  it('onmouseover 属性被移除', () => {
    const result = sanitizeHtml('<div onmouseover="alert(1)">text</div>')
    expect(result).not.toContain('onmouseover')
  })

  it('多个事件属性同时被移除', () => {
    const result = sanitizeHtml('<div onclick="a()" onmouseover="b()" onload="c()">text</div>')
    expect(result).not.toContain('onclick')
    expect(result).not.toContain('onmouseover')
    expect(result).not.toContain('onload')
    expect(result).toContain('text')
  })

  // ============ 危险协议过滤 ============
  it('href="javascript:" 被中和', () => {
    const result = sanitizeHtml('<a href="javascript:alert(1)">click</a>')
    expect(result).not.toContain('javascript:alert')
  })

  it('src="javascript:" 被中和', () => {
    const result = sanitizeHtml('<img src="javascript:alert(1)">')
    expect(result).not.toContain('javascript:alert')
  })

  it('href="vbscript:" 被中和', () => {
    const result = sanitizeHtml('<a href="vbscript:msgbox(1)">click</a>')
    expect(result).not.toContain('vbscript:msgbox')
  })

  it('src="data:" 被中和', () => {
    const result = sanitizeHtml('<img src="data:text/html,<script>alert(1)</script>">')
    expect(result).not.toContain('data:text/html')
  })

  it('单引号 javascript: 协议被中和', () => {
    const result = sanitizeHtml("<a href='javascript:alert(1)'>click</a>")
    expect(result).not.toContain('javascript:alert')
  })

  // ============ 危险 CSS 过滤 ============
  it('style 中的 expression() 被移除', () => {
    const result = sanitizeHtml('<div style="width:expression(alert(1))">text</div>')
    expect(result).not.toContain('expression')
  })

  it('style 中的 javascript: 被移除', () => {
    const result = sanitizeHtml('<div style="background:url(javascript:alert(1))">text</div>')
    expect(result).not.toContain('javascript:alert')
  })

  it('style 中的 behavior 被移除', () => {
    const result = sanitizeHtml('<div style="behavior:url(evil.htc)">text</div>')
    expect(result).not.toContain('behavior')
  })

  it('style 中的 @import 被移除', () => {
    const result = sanitizeHtml('<div style="@import url(evil.css)">text</div>')
    expect(result).not.toContain('@import')
  })

  // ============ 组合攻击 ============
  it('嵌套攻击: script + onclick + javascript:', () => {
    const html = '<div onclick="alert(1)"><script>document.cookie</script><a href="javascript:alert(2)">x</a></div>'
    const result = sanitizeHtml(html)
    expect(result).not.toContain('onclick')
    expect(result).not.toContain('<script')
    expect(result).not.toContain('javascript:alert')
  })

  it('img onerror 经典 XSS 被防御', () => {
    const html = '<img src="x" onerror="alert(document.cookie)">'
    const result = sanitizeHtml(html)
    expect(result).not.toContain('onerror')
    expect(result).not.toContain('document.cookie')
  })

  it('SVG onload XSS 被防御', () => {
    const html = '<svg onload="alert(1)">'
    const result = sanitizeHtml(html)
    expect(result).not.toContain('onload')
  })

  // ============ 安全内容不被破坏 ============
  it('安全链接保留', () => {
    const html = '<a href="https://example.com">link</a>'
    expect(sanitizeHtml(html)).toBe(html)
  })

  it('安全图片保留', () => {
    const html = '<img src="https://example.com/img.png" alt="image">'
    expect(sanitizeHtml(html)).toBe(html)
  })

  it('安全样式保留', () => {
    const html = '<div style="color:#fff;font-size:14px">text</div>'
    expect(sanitizeHtml(html)).toBe(html)
  })
})
