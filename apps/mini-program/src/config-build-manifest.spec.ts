import { existsSync, readFileSync, readdirSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * V2-only 构建清单守卫（分包时代版，T-D1）：
 *  - app.config.ts 注册的每个页面（主包 pages + subPackages）都必须有对应源码文件；
 *  - 源码里所有静态 `/v2/pages...` 导航目标都必须已注册且文件存在；
 *  - tabBar 入口必须落在主包页面集合内（微信约束：tab 页不可进分包）；
 *  - 不残留 V1 的 `package_`/`'pages/` 注册痕迹。
 */
const appConfigSource = readFileSync(
  resolve(process.cwd(), 'src', 'app.config.ts'),
  'utf8',
)

const sourceRoot = resolve(process.cwd(), 'src')

/** 主包页面：`pages: [...]` 里以 v2/pages/ 开头的条目。 */
const mainPages = [...appConfigSource.matchAll(/'([\w/-]+)'/g)]
  .map((match) => match[1])
  .filter((page) => page.startsWith('v2/pages/'))

/** 分包：`root: 'xxx', pages: [...]` 结构 → 拼出全路径页面集合。 */
const subPackagePages = [...appConfigSource.matchAll(/root: '([\w/-]+)',\s*\n\s*pages: \[([^\]]*)\]/g)]
  .flatMap((block) => {
    const root = block[1]
    return [...block[2].matchAll(/'([\w/-]+)'/g)].map((page) => `${root}/${page[1]}`)
  })

const allRegisteredPages = [...mainPages, ...subPackagePages]

/** 静态导航目标同时覆盖主包 /v2/pages/** 与分包 /v2/pages-trade/**。 */
const collectStaticNavigationTargets = () => {
  const collect = (directory: string): string[] =>
    readdirSync(directory, { withFileTypes: true }).flatMap((entry) => {
      const path = resolve(directory, entry.name)
      if (entry.isDirectory()) return collect(path)
      return /\.(?:ts|vue)$/.test(entry.name) ? [readFileSync(path, 'utf8')] : []
    })
  const sources = [...collect(resolve(sourceRoot, 'v2', 'pages')), ...collect(resolve(sourceRoot, 'v2', 'pages-trade'))]
  return sources.flatMap((source) =>
    [...source.matchAll(/['"`]\/(v2\/pages[\w/-]+)(?:\?[^'"`]*)?['"`]/g)].map((match) => match[1]),
  )
}

describe('mini-program build manifest (V2-only, 分包时代)', () => {
  it('注册的每个页面（主包+分包）都有对应源码文件', () => {
    expect(mainPages.length).toBeGreaterThan(0)
    const missing = allRegisteredPages.filter((page) => !existsSync(resolve(sourceRoot, `${page}.vue`)))
    expect(missing).toEqual([])
  })

  it('分包页面集合非空且根目录存在于源码', () => {
    expect(subPackagePages.length).toBeGreaterThan(0)
    for (const page of subPackagePages) {
      expect(existsSync(resolve(sourceRoot, `${page}.vue`)), page).toBe(true)
    }
  })

  it('不残留 V1 页面注册痕迹', () => {
    expect(appConfigSource).not.toMatch(/package_/)
    expect(appConfigSource).not.toMatch(/'pages\//)
  })

  it('注册的每个页面都有 index.config.ts（缺则页面标题落到全局默认，导航栏显示应用名）', () => {
    const missing = allRegisteredPages.filter((page) => !existsSync(resolve(sourceRoot, `${page}.config.ts`)))
    expect(missing).toEqual([])
  })

  it('静态导航目标 /v2/pages** 均已注册且文件存在', () => {
    const issues = [...new Set(collectStaticNavigationTargets())].flatMap((target) => {
      return [
        ...(allRegisteredPages.includes(target) ? [] : [`${target}: runtime manifest entry is missing`]),
        ...(existsSync(resolve(sourceRoot, `${target}.vue`)) ? [] : [`${target}: source page is missing`]),
      ]
    })
    expect(issues).toEqual([])
  })

  it('tabBar 入口均为主包页面（微信约束：tab 页不可进分包）', () => {
    const tabBarBlock = appConfigSource.match(/tabBar:\s*\{[\s\S]*?\n {2}\},/)?.[0] ?? ''
    const tabPages = [...tabBarBlock.matchAll(/pagePath: '([^']+)'/g)].map((match) => match[1])
    expect(tabPages.length).toBe(3)
    for (const page of tabPages) {
      expect(mainPages).toContain(page)
      expect(subPackagePages).not.toContain(page)
    }
  })
})
