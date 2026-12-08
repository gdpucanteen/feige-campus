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

const configIndexSource = readFileSync(resolve(process.cwd(), 'config', 'index.ts'), 'utf8')

const sourceRoot = resolve(process.cwd(), 'src')

/**
 * 主包页面：`pages: [...]` 块内的 v2 条目。
 * 2026-12-01 起分包 root 也写成 `v2/pages/<page>`（单页分包），不能再对全文做正则，
 * 否则 root 会被误当成主包页面；这里只切出 defineAppConfig 顶层的 pages 数组。
 */
const mainPagesBlock = appConfigSource.match(/\n {2}pages: \[([\s\S]*?)\n {2}\],/)?.[1] ?? ''
const mainPages = [...mainPagesBlock.matchAll(/'([\w/-]+)'/g)]
  .map((match) => match[1])
  .filter((page) => page.startsWith('v2/pages/'))

/**
 * 分包：`root: 'xxx', pages: [...]` 结构 → 拼出全路径页面集合。
 * 2026-12-01 起支持"单页分包"（root 即页面目录，pages 只有 'index'），写成一行，
 * 因此 root 与 pages 之间不再强制换行。
 */
const subPackagePages = [...appConfigSource.matchAll(/root: '([\w/-]+)',\s*pages: \[([^\]]*)\]/g)]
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

  // H5 标题串页（P2-4）：Taro 4 的 H5 navigation-bar 在页面没有 navigationBarTitleText 时
  // 沿用 document.title，而 document.title 是上一页写进去的 → 返回栏标题显示上一页的名字。
  // 缺失的配置不会让构建失败（definePageConfig 是可选的），只能靠这条清单守卫兜住。
  it('注册的每个页面都有 index.config.ts 且声明了 navigationBarTitleText', () => {
    const missingConfig = allRegisteredPages.filter(
      (page) => !existsSync(resolve(sourceRoot, `${page}.config.ts`)),
    )
    expect(missingConfig).toEqual([])

    const missingTitle = allRegisteredPages.filter((page) => {
      const configPath = resolve(sourceRoot, `${page}.config.ts`)
      if (!existsSync(configPath)) return true
      return !/navigationBarTitleText\s*:/.test(readFileSync(configPath, 'utf8'))
    })
    expect(missingTitle).toEqual([])
  })

  it('config/ 目录已纳入 h5 与 mini 的 compile.include（src→config 的 TS 导入必须走 babel-loader）', () => {
    // Taro 的 script 规则 include 默认只覆盖 sourceDir(=src)：src/app.ts 引用
    // config/h5-routes.ts 时，落在 src 外的 .ts 被 webpack 当纯 JS 解析，
    // `as const` / 类型注解当场 ModuleParseError（2026-10-13 实测构建红，
    // Compiled with some errors, Unexpected token (14:69)）。
    // 官方扩展点是 compile.include；一旦被删回去，构建到 92% 才炸，极难定位，
    // 所以在这里钉死：h5 与 mini 两端各有一份 path.resolve(__dirname)。
    const occurrences = configIndexSource.match(/path\.resolve\(__dirname\),/g) ?? []
    expect(occurrences.length).toBeGreaterThanOrEqual(2)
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
