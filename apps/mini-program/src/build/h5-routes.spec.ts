import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import { H5_EDITOR_PREVIEW_ALIAS, H5_LOWCODE_ALIASES } from '../../config/h5-routes'

const configSource = readFileSync(resolve(process.cwd(), 'config', 'index.ts'), 'utf8')

describe('H5 路由别名清单（P3-5）', () => {
  it('别名都是绝对路径且不重复', () => {
    const all = [...H5_LOWCODE_ALIASES, H5_EDITOR_PREVIEW_ALIAS]
    expect(all.length).toBeGreaterThan(1)
    for (const alias of all) expect(alias.startsWith('/')).toBe(true)
    expect(new Set(all).size).toBe(all.length)
  })

  it('config/index.ts 的 customRoutes 复用本清单（不再两处硬编码）', () => {
    // 之前别名在 config 与 app.ts 各写一份，改一处忘一处：
    // 别名能进页面但外壳多挂一条返回栏（或反之）——这类漂移编译期不报错，只能靠这条断言兜住。
    expect(configSource).toContain('H5_LOWCODE_ALIASES')
    expect(configSource).toContain('H5_EDITOR_PREVIEW_ALIAS')
    const customRoutesBlock = configSource.match(/customRoutes:\s*\{[\s\S]*?\n {8}\},/)?.[0] ?? ''
    expect(customRoutesBlock).not.toBe('')
    expect(customRoutesBlock).not.toMatch(/'(?:\/home|\/activity|\/product|\/editor-preview-v3)'/)
  })

  it('app.ts 从本清单取别名做 chromeless 判定', () => {
    const appSource = readFileSync(resolve(process.cwd(), 'src', 'app.ts'), 'utf8')
    expect(appSource).toContain('H5_LOWCODE_ALIASES')
    expect(appSource).toContain('H5_EDITOR_PREVIEW_ALIAS')
    expect(appSource).toMatch(/H5_LOWCODE_ALIASES\.some/)
  })
})
