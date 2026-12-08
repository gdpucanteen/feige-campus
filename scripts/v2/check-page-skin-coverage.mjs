/**
 * 页面皮肤目录覆盖率门禁（2026-11-09）。
 *
 * 「每个页面都能在低代码里自定义外观」这条承诺的机械护栏：
 * app.config.ts 注册的每个页面，必须在管理端 page-catalog.ts 里有同名 pageKey 的皮肤条目，
 * 反之目录里也不允许出现不存在的页面（会做出点不开的编辑入口）。
 *
 * pageKey 口径与 shared/page-skin.ts 的 pageKeyForRoute 一致：页面目录名。
 *
 * 用法：node scripts/v2/check-page-skin-coverage.mjs [--selftest]
 * 退出码：0 = 一致；1 = 有差异（缺皮肤条目 / 目录指向不存在的页面 / 数量不一致）。
 * --selftest 用内存夹具自证判别力（不读真文件、不改磁盘），供 CI 每次都复核这把尺子。
 */
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import path from 'node:path'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..')
const APP_CONFIG = path.join(root, 'apps/mini-program/src/app.config.ts')
const CATALOG = path.join(root, 'apps/admin/src/v2/views/page-skin/page-catalog.ts')

/** app.config.ts → 页面目录名集合（主包 + 分包，口径同 pageKeyForRoute）。 */
function pageKeysOfAppConfig(source) {
  const main = /pages:\s*\[(.*?)\]/s.exec(source)?.[1] ?? ''
  const mainPages = [...main.matchAll(/'([^']+)'/g)].map((item) => item[1])
  const keys = new Set(mainPages.map((page) => page.split('/').at(-2) ?? page))
  const subPackages = [...source.matchAll(/root:\s*'([^']+)',\s*pages:\s*\[(.*?)\]/gs)]
  for (const match of subPackages) {
    const root = match[1]
    const body = match[2]
    for (const page of body.matchAll(/'([^']+)'/g)) {
      // 拼全路径再取目录名：兼容 `pages-trade` 多页分包与 2026-12-01 起的
      // "单页分包"（root 即页面目录、pages 只有 'index'，如 root: 'v2/pages/content-detail'）。
      const full = `${root}/${page[1]}`
      keys.add(full.split('/').at(-2) ?? full)
    }
  }
  return keys
}

/** page-catalog.ts → 皮肤条目 key 集合。 */
function catalogKeys(source) {
  return new Set([...source.matchAll(/key:\s*'([^']+)'/g)].map((item) => item[1]))
}

/** 纯比对：返回报告与失败原因，不碰进程退出码，便于自证。 */
function compare(appSource, catalogSource) {
  const appKeys = pageKeysOfAppConfig(appSource)
  const catalog = catalogKeys(catalogSource)
  const missing = [...appKeys].filter((key) => !catalog.has(key)).sort()
  const extra = [...catalog].filter((key) => !appKeys.has(key)).sort()
  const report = { pages: appKeys.size, catalog: catalog.size, missingInCatalog: missing, staleInCatalog: extra }
  if (missing.length || extra.length) return { report, failed: true, reason: '页面与皮肤目录不一致' }
  if (appKeys.size !== catalog.size) return { report, failed: true, reason: '数量不一致（可能存在重复 key）' }
  return { report, failed: false, reason: '' }
}

const argv = process.argv.slice(2)
const SELFTEST = argv.includes('--selftest')

if (SELFTEST) {
  const APP_FIXTURE = `export default defineAppConfig({
  pages: [
    'pages/feed/index',
    'pages/profile/index',
  ],
  subPackages: [
    { root: 'pages-trade', pages: ['notifications/index', 'orders/index'] },
  ],
})
`
  const CATALOG_FIXTURE = `export const PAGE_CATALOG = [
  { key: 'feed' },
  { key: 'profile' },
  { key: 'notifications' },
  { key: 'orders' },
]
`
  let cases = 0
  const fail = (message) => {
    console.error(`[check-page-skin-coverage] --selftest 失败：${message}`)
    process.exit(1)
  }

  // 例 1：夹具一致 → 不判红（否则这条门禁无法区分"真正一致"与"永远红"）。
  {
    const result = compare(APP_FIXTURE, CATALOG_FIXTURE)
    cases += 1
    if (result.failed) fail(`一致夹具被判红：${result.reason}`)
    if (result.report.pages !== 4 || result.report.catalog !== 4) fail(`夹具页数算错：${JSON.stringify(result.report)}`)
  }

  // 例 2：app 侧少一条皮肤条目 → 必须点名缺的那一个。
  {
    const result = compare(APP_FIXTURE, CATALOG_FIXTURE.replace("  { key: 'orders' },\n", ''))
    cases += 1
    if (!result.failed) fail('删掉一条皮肤条目仍未判红')
    if (!result.report.missingInCatalog.includes('orders')) fail(`未点名缺失页面：${JSON.stringify(result.report)}`)
  }

  // 例 3：目录里多一条不存在的页面 → 必须点名"点不开的入口"。
  {
    const result = compare(APP_FIXTURE, CATALOG_FIXTURE + "  { key: 'ghost' },\n")
    cases += 1
    if (!result.failed) fail('目录多出一条幽灵页面仍未判红')
    if (!result.report.staleInCatalog.includes('ghost')) fail(`未点名幽灵页面：${JSON.stringify(result.report)}`)
  }

  // 例 4：app 侧页面消失但目录保留 → 同上，注意这条不是"缺条目"而是"目录过期"。
  {
    const result = compare(APP_FIXTURE.replace("    'pages/feed/index',\n", ''), CATALOG_FIXTURE)
    cases += 1
    if (!result.failed) fail('删掉页面后目录残留仍未判红')
    if (!result.report.staleInCatalog.includes('feed')) fail(`未点名过期条目：${JSON.stringify(result.report)}`)
  }

  // 例 5：单页分包（root = 页面目录，pages 只有 'index'）也要算出页面目录名。
  {
    const SINGLE_PACKAGE_FIXTURE = `export default defineAppConfig({
  pages: ['v2/pages/feed/index'],
  subPackages: [
    { root: 'v2/pages/content-detail', pages: ['index'] },
  ],
})
`
    const result = compare(SINGLE_PACKAGE_FIXTURE, `export const PAGE_CATALOG = [
  { key: 'feed' },
  { key: 'content-detail' },
]
`)
    cases += 1
    if (result.failed) fail(`单页分包夹具被判红：${result.reason} ${JSON.stringify(result.report)}`)
  }

  console.log(`[check-page-skin-coverage] --selftest 通过：${cases} 例（一致不判红 / 缺条目 / 幽灵条目 / 目录过期 / 单页分包）`)
  process.exit(0)
}

const appSource = readFileSync(APP_CONFIG, 'utf8')
const catalogSource = readFileSync(CATALOG, 'utf8')
const { report, failed, reason } = compare(appSource, catalogSource)

console.log(`[check-page-skin-coverage] ${JSON.stringify(report)}`)

if (failed) {
  for (const key of report.missingInCatalog) console.error(`  ✗ 页面缺少皮肤条目: ${key}`)
  for (const key of report.staleInCatalog) console.error(`  ✗ 皮肤目录指向不存在的页面: ${key}`)
  console.error(`[check-page-skin-coverage] 失败：${reason}`)
  process.exit(1)
}
console.log(`[check-page-skin-coverage] 通过：${report.pages} 个页面与皮肤目录一一对应`)
