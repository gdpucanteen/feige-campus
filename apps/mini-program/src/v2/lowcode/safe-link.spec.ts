/**
 * 低代码入口链接收窄（2026-11-22）：只放行站内绝对路径。
 */
import { describe, expect, it } from 'vitest'
import { safeImageSrc, safeMiniProgramLink } from './safe-link'

describe('safeMiniProgramLink', () => {
  it('放行 /v2/ 与 /pages/ 站内绝对路径（含查询串）', () => {
    expect(safeMiniProgramLink('/v2/pages-trade/notifications/index')).toBe('/v2/pages-trade/notifications/index')
    expect(safeMiniProgramLink(' /v2/pages/content-detail/index?id=ct-1 ')).toBe('/v2/pages/content-detail/index?id=ct-1')
    expect(safeMiniProgramLink('/pages/index/index')).toBe('/pages/index/index')
  })

  it('拒绝外链、协议、协议相对 URL 与反斜杠', () => {
    expect(safeMiniProgramLink('https://evil.example/x')).toBeNull()
    expect(safeMiniProgramLink('//evil.example/x')).toBeNull()
    expect(safeMiniProgramLink('javascript:alert(1)')).toBeNull()
    expect(safeMiniProgramLink('data:text/html,hi')).toBeNull()
    expect(safeMiniProgramLink('/v2/\\evil')).toBeNull()
    expect(safeMiniProgramLink('/v2/pages/a b')).toBeNull()
  })

  it('拒绝非站内相对路径与超长配置', () => {
    expect(safeMiniProgramLink('pages/index/index')).toBeNull()
    expect(safeMiniProgramLink('/api/v2/x')).toBeNull()
    expect(safeMiniProgramLink(`/v2/${'a'.repeat(600)}`)).toBeNull()
    expect(safeMiniProgramLink(undefined)).toBeNull()
  })
})

describe('safeImageSrc（2026-11-28 图片 scheme 收窄）', () => {
  it('放行 http(s) 与站内相对路径', () => {
    expect(safeImageSrc('https://cdn.example.com/a/b.png?x=1')).toBe('https://cdn.example.com/a/b.png?x=1')
    expect(safeImageSrc(' http://127.0.0.1:8092/assets/a.png ')).toBe('http://127.0.0.1:8092/assets/a.png')
    expect(safeImageSrc('/api/v2/assets/abc')).toBe('/api/v2/assets/abc')
    expect(safeImageSrc('assets/local.png')).toBe('assets/local.png')
  })

  it('拒绝 data/blob/file/javascript 与协议相对地址', () => {
    expect(safeImageSrc('data:image/png;base64,AAAA')).toBeNull()
    expect(safeImageSrc('blob:https://x/y')).toBeNull()
    expect(safeImageSrc('file:///etc/passwd')).toBeNull()
    expect(safeImageSrc('javascript:alert(1)')).toBeNull()
    expect(safeImageSrc('//evil.example/pixel.gif')).toBeNull()
    expect(safeImageSrc('ftp://evil.example/a.png')).toBeNull()
  })

  it('拒绝空白/反斜杠/超长/空值', () => {
    expect(safeImageSrc('https://cdn.example.com/a b.png')).toBeNull()
    expect(safeImageSrc('https://cdn.example.com\\a.png')).toBeNull()
    expect(safeImageSrc(`https://cdn.example.com/${'a'.repeat(2100)}`)).toBeNull()
    expect(safeImageSrc(undefined)).toBeNull()
    expect(safeImageSrc('')).toBeNull()
  })
})
