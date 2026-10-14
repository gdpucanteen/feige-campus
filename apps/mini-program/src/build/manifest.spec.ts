import { readFileSync } from 'node:fs'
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
}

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
})
