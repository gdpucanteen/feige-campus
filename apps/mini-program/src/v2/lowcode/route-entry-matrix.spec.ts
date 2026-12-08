/**
 * 入口矩阵守护（第七轮，2026-10-24）。
 *
 * 把"发布后每个页面都能在前端生效"从人工抽查变成机械断言。用户侧完整闭环是：
 *   发布中心发布/应用 → 前端入口进入对应 lowcode 宿主（H5 别名或小程序 lowcode/index?pageKey=）
 *   → 渲染当前 PUBLISHED 版本。任何一个环节悬空（页面没注册、别名没命中、模板没登记路由），
 *   发布中心显示"已发布"但用户根本进不去——假闭环。
 *
 * 本矩阵守护四件事：
 *   1. route-registry 每条 pageKey 的 miniProgram 页面必须真实注册在 app.config
 *      （主包 pages / pages-trade 分包）——否则小程序端跳转直接失败。
 *   2. 模板体系（LOWCODE_TEMPLATES）每个模板 pageKey 必须能经 lowcode 宿主渲染：
 *      LOWCODE_PAGE_ROUTES 有条目 + miniProgram 指向 lowcode/index + H5 别名对外可达。
 *   3. H5_LOWCODE_ALIASES 每条别名必须命中 LOWCODE_PAGE_ROUTES.h5（H5 分享/直达入口不悬空）。
 *   4. 页面注册与路由登记的 h5 别名都不重复（重复会静默覆盖、路由漂移）；
 *      miniProgram 指向 lowcode/index 的多 pageKey 共享宿主是**有意设计**（靠 ?pageKey= 区分），排除在外。
 */
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { LOWCODE_PAGE_ROUTES } from '../../../../../packages/api-contract/src/lowcode/route-registry'
import { LOWCODE_TEMPLATES } from '../../../../../packages/api-contract/src/lowcode/templates'
import { H5_EDITOR_PREVIEW_ALIAS, H5_LOWCODE_ALIASES } from '../../../config/h5-routes'

/** lowcode 宿主：多个 pageKey 共享一个落地页，靠 ?pageKey= 区分（排除在重复检测外）。 */
const LOWCODE_HOST = '/v2/pages/lowcode/index'

/**
 * 壳页宿主：`*-shell` 与自己的原生页共用同一条 miniProgram 路径（LowcodeShell 就挂在原生页内部），
 * 属"一个宿主页、两种 pageKey"的有意设计，和 lowcode 宿主同理排除在重复检测外。
 * 从注册表推导而不是硬编码，登记增减时这里自动跟上。
 */
const SHELL_HOSTS = new Set(
  LOWCODE_PAGE_ROUTES.filter((r) => r.pageKey.endsWith('-shell') || r.pageKey.endsWith('-slot')).map((r) => r.miniProgram ?? ''),
)

/** app.config.ts 静态清单提取：主包 pages + 分包（root 拼接）+ tabBar pagePath + customRoutes 值。 */
function registeredMiniProgramPages(): Set<string> {
  const raw = readFileSync(`${process.cwd()}/src/app.config.ts`, 'utf8')
  const pages = new Set<string>()
  // 主包 pages / tabBar pagePath / customRoutes 值：'v2/…/index'（可能有前导斜杠）
  for (const m of raw.matchAll(/'(\/?(?:v2\/)[^']*?\/index)'/g)) {
    pages.add(m[1].replace(/^\//, ''))
  }
  // 分包：root: 'v2/pages-trade' + pages 内 'xxx/index'（相对路径，需拼 root）。
  // 2026-12-01 起有"单页分包"写法（root 即页面目录，pages 只有 'index'），两种都要认。
  for (const block of raw.matchAll(/root: '([^']+)',\s*pages: \[([\s\S]*?)\]/g)) {
    const root = block[1].replace(/^\//, '')
    for (const m of block[2].matchAll(/'([^']+)'/g)) {
      const rel = m[1].replace(/^\//, '')
      pages.add(rel === 'index' || rel.endsWith('/index') ? `${root}/${rel}` : `${root}/${rel}/index`)
    }
  }
  return pages
}

function normalized(path: string): string {
  return path.startsWith('/') ? path.slice(1) : path
}

describe('低代码发布生效入口矩阵', () => {
  const pages = registeredMiniProgramPages()

  it('页面纳管清单里的每个 pageKey 在小程序端都有真实注册的落地页', () => {
    const missing: string[] = []
    for (const route of LOWCODE_PAGE_ROUTES) {
      if (!route.miniProgram) continue
      if (!pages.has(normalized(route.miniProgram))) missing.push(`${route.pageKey} → ${route.miniProgram}`)
    }
    expect(missing, '以下 pageKey 的 miniProgram 页面未在 app.config 注册，跳转会直接失败').toEqual([])
  })

  it('每个模板 pageKey 都能经 lowcode 宿主渲染（路由登记 + 小程序宿主 + H5 别名）', () => {
    const templateKeys = LOWCODE_TEMPLATES.map((t) => t.schema.pageKey)
    const issues: string[] = []
    for (const key of templateKeys) {
      const route = LOWCODE_PAGE_ROUTES.find((r) => r.pageKey === key)
      if (!route) {
        issues.push(`${key}: 未登记 LOWCODE_PAGE_ROUTES`)
        continue
      }
      if (route.miniProgram !== LOWCODE_HOST) {
        issues.push(`${key}: miniProgram=${route.miniProgram}，不经 lowcode 宿主无法按 pageKey 渲染草稿/发布版`)
      }
      if (!route.h5) issues.push(`${key}: 缺 H5 别名，H5 端无法直达`)
    }
    expect(issues, '模板必须能经 lowcode 宿主渲染（发布后前端生效的前提）').toEqual([])
  })

  it('H5 别名全部命中路由登记（分享/直达入口不悬空）', () => {
    const h5Routes = new Set(LOWCODE_PAGE_ROUTES.map((r) => r.h5).filter(Boolean))
    const dangling = H5_LOWCODE_ALIASES.filter((alias) => !h5Routes.has(alias))
    expect(dangling, '以下 H5 别名没有对应 pageKey 路由，访问会 404/回落首页').toEqual([])
    const missing = LOWCODE_TEMPLATES
      .map((t) => LOWCODE_PAGE_ROUTES.find((r) => r.pageKey === t.schema.pageKey)?.h5)
      .filter((h5): h5 is string => Boolean(h5) && !H5_LOWCODE_ALIASES.includes(h5 as (typeof H5_LOWCODE_ALIASES)[number]))
    expect(missing, '以下模板 H5 别名为空：路由登记了但 H5 直达进不去').toEqual([])
  })

  it('H5 低代码别名只指向低代码宿主，不把原生页路径当别名', () => {
    const nativeAliases = H5_LOWCODE_ALIASES.filter((alias) => {
      const route = LOWCODE_PAGE_ROUTES.find((r) => r.h5 === alias)
      return route !== undefined && route.miniProgram !== LOWCODE_HOST
    })
    expect(
      nativeAliases,
      '以下别名命中的是原生页；H5_LOWCODE_ALIASES 映射到低代码宿主，塞进来会以空 pageKey 进错页面',
    ).toEqual([])
  })

  it('编辑器预览别名也已注册为真实页面', () => {
    expect(pages.has(`v2/pages/${normalized(H5_EDITOR_PREVIEW_ALIAS)}/index`)).toBe(true)
  })

  it('miniProgram（除共享宿主）与 h5 路径均无重复登记', () => {
    const mp = LOWCODE_PAGE_ROUTES.map((r) => r.miniProgram).filter(
      (v): v is string => typeof v === 'string' && v !== LOWCODE_HOST && !SHELL_HOSTS.has(v),
    )
    const h5 = LOWCODE_PAGE_ROUTES.map((r) => r.h5).filter((v): v is string => Boolean(v))
    const mpDup = mp.filter((v, i) => mp.indexOf(v) !== i)
    const h5Dup = h5.filter((v, i) => h5.indexOf(v) !== i)
    expect({ miniProgramDup: [...new Set(mpDup)], h5Dup: [...new Set(h5Dup)] }).toEqual({
      miniProgramDup: [],
      h5Dup: [],
    })
  })
})
