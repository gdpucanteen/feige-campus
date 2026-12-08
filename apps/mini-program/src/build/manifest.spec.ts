import { existsSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

const indexHtml = readFileSync(resolve(process.cwd(), 'src', 'index.html'), 'utf8')
const manifestRaw = readFileSync(resolve(process.cwd(), 'src', 'manifest.webmanifest'), 'utf8')
const configSource = readFileSync(resolve(process.cwd(), 'config', 'index.ts'), 'utf8')

const manifest = JSON.parse(manifestRaw) as {
  name?: string
  short_name?: string
  start_url?: string
  scope?: string
  display?: string
  theme_color?: string
  icons?: Array<{ src?: string; sizes?: string; type?: string; purpose?: string }>
}

describe('H5 图片选择器与本地字节读取', () => {
  const reportPolicy = readFileSync(resolve(process.cwd(), '../../docker-v2/nginx/includes/csp-report-only.inc'), 'utf8')
  it('允许图片预览及 fetch 本地 blob，业务网络连接限于同源', () => {
    const policy = indexHtml.match(/http-equiv="Content-Security-Policy"\s+content="([^"]+)"/i)?.[1] ?? ''
    const sources = (directive: string) => policy.split(';').map(rule => rule.trim().split(/\s+/))
      .find(tokens => tokens[0] === directive)?.slice(1)
    expect(sources('img-src')).toContain('blob:')
    expect(sources('connect-src')).toEqual(["'self'", 'blob:'])
    const header = reportPolicy.split('add_header Content-Security-Policy-Report-Only "').at(-1) ?? ''
    expect(header.match(/connect-src ([^;]+)/)?.[1].split(/\s+/)).toContain('blob:')
  })
})

describe('PWA manifest（P3-4）', () => {
  it('是合法 JSON 且字段齐备', () => {
    expect(manifest.name).toBeTruthy()
    expect(manifest.short_name).toBeTruthy()
    expect(manifest.display).toBe('standalone')
    expect(manifest.start_url?.startsWith('/')).toBe(true)
    expect(manifest.scope).toBe('/')
  })

  it('index.html 引了它，且 href 与 copy 目标一致（落错目录 = 静默 404）', () => {
    const href = indexHtml.match(/<link\s+rel="manifest"\s+href="([^"]+)"/)?.[1]
    expect(href).toBe('/manifest.webmanifest')
    expect(configSource).toContain("from: 'src/manifest.webmanifest'")
    expect(configSource).toContain("to: 'manifest.webmanifest'")
    // 2026-10-15 真 bug 复盘暴露的盲区：上面两条只证明「配置里有拷贝」，
    // 而 copy 的 `to` 相对项目根 ⇒ `to: 'manifest.webmanifest'` 只落在
    // apps/mini-program/（DevTools 用），H5 站点服务的是 dist/ ⇒ 浏览器按
    // /manifest.webmanifest 请求落进 SPA fallback 拿到 index.html
    // （200 但内容不是 manifest，PWA 静默不可安装）。
    // 不断言 dist 目标，就等于放过「拷错目录」整类回归——当天正是这么漏的。
    expect(configSource).toContain("to: 'dist/manifest.webmanifest'")
  })

  it('manifest 的 theme_color 与 index.html 的 theme-color 一致（两处漂移 = 地址栏颜色打架）', () => {
    const meta = indexHtml.match(/<meta\s+name="theme-color"\s+content="([^"]+)"/)?.[1]
    expect(meta).toBeTruthy()
    expect(manifest.theme_color).toBe(meta)
  })

  it('不注册 Service Worker（本轮刻意不做：缓存行业务风险 > 弱网收益）', () => {
    expect(indexHtml).not.toMatch(/serviceWorker|service-worker/)
    expect(configSource).not.toMatch(/serviceWorker|service-worker/)
  })

  // 2026-10-15 补（报告第 8 条后续项闭环）：icons 曾是"登记了后续项却一直空着"的字段。
  // 这套断言同时守住三件事：icons 真在 manifest 里、源文件真在仓库里、拷贝真进 dist——
  // 第三点是 2026-10-15 manifest 真 bug 的同款盲区（copy 的 `to` 相对项目根）。
  it('icons 齐备：192/512 两张、源文件存在、拷贝直达 dist（可安装提示的前置）', () => {
    const sizes = (manifest.icons ?? []).map((icon) => icon.sizes)
    expect(sizes).toContain('192x192')
    expect(sizes).toContain('512x512')
    for (const icon of manifest.icons ?? []) {
      expect(icon.type).toBe('image/png')
      expect(icon.src).toBeTruthy()
      // icons.src 相对 manifest URL（站点根）⇒ 仓库里必须找得到对应源文件
      expect(existsSync(resolve(process.cwd(), 'src', icon.src!))).toBe(true)
    }
    // iOS 不读 manifest 的 icons，靠 apple-touch-icon（指向 192 那张）
    expect(indexHtml).toMatch(/<link\s+rel="apple-touch-icon"\s+href="\/assets\/pwa\/icon-192\.png"/)
    expect(configSource).toContain("from: 'src/assets/pwa'")
    expect(configSource).toContain("to: 'dist/assets/pwa'")
  })

  it('index.html 声明了标签页 icon，且指向已拷贝的 192 图标（AI1-3：无 favicon = 浏览器请求 404）', () => {
    const icon = indexHtml.match(/<link\s+rel="icon"\s+[^>]*href="([^"]+)"/)?.[1]
    expect(icon).toBe('/assets/pwa/icon-192.png')
    expect(existsSync(resolve(process.cwd(), 'src', 'assets', 'pwa', 'icon-192.png'))).toBe(true)
  })
})
