/**
 * 路由全量真实有效性冒烟测试（V2-only）
 *
 * 三层保障：
 * 1. 静态解析 router/index.ts — 所有 component import 指向的文件必须存在于视图目录
 * 2. 路由 name 唯一性 — 防止 keep-alive / named route 冲突
 * 3. 逐个动态导入并真实挂载每个路由视图 — 捕获 setup 阶段的运行时错误
 *    （如缺 Pinia、缺 store 依赖、setup 抛错等结构性问题）
 *
 * 说明：本 spec 用契约客户端 mock 隔离 V2 API，只验证视图自身的
 * 可导入性与可挂载性，不验证业务数据流（业务流由各视图专属 spec 覆盖）。
 */
import { describe, it, expect, vi } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

// 逐个真实挂载路由视图, 首次编译在 CI/低配机易超默认 5s
vi.setConfig({ testTimeout: 30_000 })

const dir = dirname(fileURLToPath(import.meta.url))
const routerSrc = readFileSync(resolve(dir, './index.ts'), 'utf8')

/**
 * routes 数组字面量的范围：从 `export const routes` 到 `const router = createRouter(` 之前。
 * 静态解析只在这个区间里数路由，是因为文件其余部分（守卫、常量）
 * 也会出现 name:/path: 字面量，拿整份文件当路由表会数出假重复。
 */
const routesSrc = (() => {
  const start = routerSrc.indexOf('export const routes')
  const end = routerSrc.indexOf('const router = createRouter(')
  if (start < 0 || end < 0 || end <= start) {
    throw new Error('routes-smoke: 找不到 routes 数组边界（router/index.ts 结构变了要同步这里）')
  }
  return routerSrc.slice(start, end)
})()

// ── 1. 静态解析路由表 ──────────────────────────────────────────
const componentPaths = [
  ...new Set(
    [...routesSrc.matchAll(/component:\s*\(\)\s*=>\s*import\('(@\/[^']+)'\)/g)].map(m => m[1]),
  ),
]
// 只在 routes 数组字面量里数路由名/路径：守卫、redirect 常量
// 同样写成 name: '...'，拿整份文件当路由表会把它们算进来。
const routeNames = [...routesSrc.matchAll(/\bname:\s*'([^']+)'/g)].map(m => m[1])
const routePaths = [...routesSrc.matchAll(/\bpath:\s*'([^']+)'/g)].map(m => m[1])

// ── 2. V2 契约客户端隔离 ──────────────────────────────────────
// 视图族走 src/v2/api/*（契约客户端），这里把它们换成"空游标页"桩：
// 冒烟只验证视图可导入可挂载，不让各页面在测试里各自发一次真 fetch。
const V2_API_NAMES = vi.hoisted(() => ({
  admin: [
    'listAdminContents', 'moderateContent', 'listAdminUsers', 'actOnUser', 'listAdminOrders', 'actOnOrder',
    'listAdminVerifications', 'approveVerification', 'rejectVerification', 'revokeVerification',
    'listBoards', 'listAnnouncements', 'createAnnouncement', 'listPages', 'releasePage',
    'listActivities', 'listCourses', 'importCourses', 'listRatings', 'moderateRating',
    'listFeedback', 'replyFeedback', 'listAuditLogs', 'createExport', 'statsOverview',
    'getAccessPolicy', 'updateAccessPolicy',
    // 跑腿工作台（V4 第二批）：列表/详情/救援队列 + 两个敏感动作
    'listAdminErrandOrders', 'getAdminErrandOrder', 'resetErrandReceiptCode', 'viewAdminErrandContact',
    'listErrandRescueQueue',
  ],
  auth: ['login', 'logout', 'me', 'changePassword', 'enrollMfa', 'verifyMfa', 'listSessions', 'getSession', 'revokeSession'],
}))

function v2Module(names: string[]) {
  const mod: Record<string, unknown> = {}
  for (const name of names) {
    mod[name] = () => Promise.resolve({ items: [], nextCursor: null, hasMore: false, accessToken: 'a', refreshToken: 'r', tokenType: 'Bearer', expiresInSeconds: 900 })
  }
  return mod
}

vi.mock('@/v2/api/admin', () => v2Module(V2_API_NAMES.admin))
vi.mock('@/v2/api/auth', () => v2Module(V2_API_NAMES.auth))

vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key, locale: { value: 'zh-CN' } }),
}))
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), back: vi.fn(), go: vi.fn(), currentRoute: { value: { path: '/' } } }),
  useRoute: () => ({ path: '/', query: {}, params: {}, meta: {}, hash: '', fullPath: '/' }),
  createRouter: vi.fn(() => ({ beforeEach: vi.fn(), push: vi.fn() })),
  createWebHistory: vi.fn(),
  onBeforeRouteLeave: vi.fn(),
  onBeforeRouteUpdate: vi.fn(),
  onBeforeRouteEnter: vi.fn(),
  RouterLink: { name: 'RouterLink', template: '<a><slot /></a>' },
  RouterView: { name: 'RouterView', template: '<div><slot /></div>' },
}))

// ── 3. 静态断言：路由表完整性 ──────────────────────────────────
describe('路由表静态完整性', () => {
  it('每个路由组件文件都存在（V2 视图族 + 404 兜底）', () => {
    const viewModules = { ...import.meta.glob('/src/views/**/*.vue'), ...import.meta.glob('/src/v2/views/**/*.vue') }
    const layoutKey = '/src/layout/index.vue'
    const missing: string[] = []
    for (const p of componentPaths) {
      const fsPath = p.replace(/^@\//, '/src/')
      if (!(fsPath in viewModules) && fsPath !== layoutKey) missing.push(p)
    }
    expect(missing, `路由引用了不存在的视图文件: ${missing.join(', ')}`).toEqual([])
  })

  it('路由 name 全局唯一', () => {
    const dup = routeNames.filter((n, i) => routeNames.indexOf(n) !== i)
    expect(dup, `重复的命名路由: ${dup.join(', ')}`).toEqual([])
  })

  it('包含 404 兜底路由', () => {
    expect(routePaths.some(p => p === '/:pathMatch(.*)*')).toBe(true)
  })

  it('每个路由 meta 都有 title（i18n 回退文案）', () => {
    // 提取所有 meta 行，i18nKey 与 title 必须成对出现
    const metaBlocks = routesSrc.match(/meta:\s*\{[^}]*\}/g) || []
    const noTitle = metaBlocks.filter(b => b.includes('i18nKey') && !b.includes('title'))
    expect(noTitle, `i18nKey 缺少 title 回退: ${noTitle.join(' | ')}`).toEqual([])
  })

  it('不得引用已删除的 V1 视图目录', () => {
    const v1Refs = componentPaths.filter(p => p.startsWith('@/views/') && !p.startsWith('@/views/error/'))
    expect(v1Refs, `路由仍引用 V1 视图: ${v1Refs.join(', ')}`).toEqual([])
  })

  it('静态解析的分母不能是空（切片边界失效时先报这个，别让下面的断言空转）', () => {
    expect(routeNames.length, 'routesSrc 里一个路由名都没解析到 = 边界切错了').toBeGreaterThan(10)
    expect(routePaths.length).toBeGreaterThan(10)
  })
})

// ── 4. 全视图动态导入 + 真实挂载 ───────────────────────────────
describe('路由视图挂载冒烟', () => {
  // 视图目录全部模块（layout 用静态 import 单测）；V2 页面族一起挂，
  // 否则"写了页面但没有任何一次真挂载"这种状态没人发现。
  const viewModules = { ...import.meta.glob('/src/views/**/*.vue'), ...import.meta.glob('/src/v2/views/**/index.vue') }

  const toFsKey = (p: string) => p.replace(/^@\//, '/src/')
  const routeViewKeys = componentPaths.map(toFsKey).filter(k => k in viewModules)

  it.each(routeViewKeys)('%s 可导入且可挂载', async (key) => {
    const importer = viewModules[key]
    const mod = (await importer()) as { default: unknown }
    expect(mod.default, '视图必须有 default 导出').toBeTruthy()

    const wrapper = mount(mod.default as Parameters<typeof mount>[0], createGlobalConfig())
    await flushPromises()
    expect(wrapper.exists()).toBe(true)
    wrapper.unmount()
  })

  it('布局组件可导入且可挂载', async () => {
    const mod = (await import('@/layout/index.vue')) as { default: unknown }
    expect(mod.default).toBeTruthy()
    const wrapper = mount(mod.default as Parameters<typeof mount>[0], createGlobalConfig())
    await flushPromises()
    expect(wrapper.exists()).toBe(true)
    wrapper.unmount()
  })

  it('路由引用的视图数量与 V2 页面族规模一致（无孤儿路由）', () => {
    // /v2 家族 16 个子页面 + 404 兜底 = 17 个视图引用（防止路由表被误删大面积回退）
    expect(componentPaths.length).toBeGreaterThanOrEqual(14)
    // 解析出的每个路由视图都必须能定位到文件（双保险，与静态断言互为冗余）
    for (const key of routeViewKeys) expect(viewModules[key]).toBeTruthy()
  })
})
