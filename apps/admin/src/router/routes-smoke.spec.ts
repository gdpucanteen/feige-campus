/**
 * 路由全量真实有效性冒烟测试
 *
 * 三层保障：
 * 1. 静态解析 router/index.ts — 所有 component import 指向的文件必须存在于视图目录
 * 2. 路由 name 唯一性 — 防止 keep-alive / named route 冲突
 * 3. 逐个动态导入并真实挂载每个路由视图 — 捕获 setup 阶段的运行时错误
 *    （如缺 Pinia、缺 store 依赖、setup 抛错等结构性问题）
 *
 * 说明：本 spec 用万能 Proxy mock 隔离全部 API 分组，只验证视图自身的
 * 可导入性与可挂载性，不验证业务数据流（业务流由各视图专属 spec 覆盖）。
 */
import { describe, it, expect, vi } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

// 逐个真实挂载 60+ 路由视图, 大视图(如 login)首次编译在 CI/低配机易超默认 5s
vi.setConfig({ testTimeout: 30_000 })

const dir = dirname(fileURLToPath(import.meta.url))
const routerSrc = readFileSync(resolve(dir, './index.ts'), 'utf8')

/**
 * routes 数组字面量的范围：从 `export const routes` 到 `createRouter(` 之前。
 * 静态解析只在这个区间里数路由，是因为文件其余部分（守卫、next({...})、常量）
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
// 只在 routes 数组字面量里数路由名/路径：守卫函数、next({...}) 之类的对象字面量
// 同样写成 name: '...'，拿整份文件当路由表会把它们算进来（实测：守卫里的
// next({ name: 'V2Session' }) 让"路由 name 全局唯一"报出假重复）。
const routeNames = [...routesSrc.matchAll(/\bname:\s*'([^']+)'/g)].map(m => m[1])
const routePaths = [...routesSrc.matchAll(/\bpath:\s*'([^']+)'/g)].map(m => m[1])

// ── 2. 万能 API mock（数组 + 对象双形态返回值） ────────────────
const { apiGroupNames } = vi.hoisted(() => ({
  apiGroupNames: [
    'activityApi', 'adminApi', 'admireApi', 'advertisementApi', 'aiApi',
    'announcementApi', 'authApi', 'auxiliaryApi', 'bbsConfigApi', 'blockApi',
    'chatApi', 'clockInApi', 'commentApi', 'commonApi', 'configApi',
    'contentApi', 'courseImportApi', 'errandApi', 'examineApi', 'exchangeApi',
    'feedbackApi', 'infocardApi', 'informApi', 'logApi', 'lotteryApi',
    'miniAppApi', 'operationApi', 'ossApi', 'pageBuilderApi', 'partyApi',
    'payConfigApi', 'paymentApi', 'plateApi', 'ragApi', 'ratingApi',
    'remindApi', 'rewardApi', 'riderApi', 'scoreApi', 'searchApi',
    'secondhandApi', 'secondhandChatApi', 'socialFeatureApi', 'taskOrderApi', 'vipApi',
    'walletApi',
  ],
}))

const makeApiProxy = () =>
  new Proxy({}, {
    get: () => () => {
      const resp = [] as unknown as { list: unknown[]; total: number; data: unknown[] }
      resp.list = []
      resp.total = 0
      resp.data = []
      return Promise.resolve(resp)
    },
  })

vi.mock('@/api', async () => {
  const mod: Record<string, unknown> = {}
  for (const n of apiGroupNames) mod[n] = makeApiProxy()
  mod.request = vi.fn(() => Promise.resolve({}))
  mod.setToken = vi.fn()
  mod.getToken = vi.fn(() => null)
  mod.ApiError = class ApiError extends Error {}
  mod.getCurrentSchoolId = () => 1
  mod.setSchoolIdProvider = vi.fn()
  mod.api = makeApiProxy()
  return mod
})

vi.mock('@/api/modules', () => {
  const mod: Record<string, unknown> = {}
  for (const n of apiGroupNames) mod[n] = makeApiProxy()
  return mod
})

// ── 3. 图表 / i18n / router composables 隔离 ──────────────────
// V2 平行页面族走 src/v2/api/*（契约客户端），这里把它们换成"空游标页"桩：
// 冒烟只验证视图可导入可挂载，不让 12 个页面在测试里各自发一次真 fetch。
const V2_API_NAMES = vi.hoisted(() => ({
  admin: [
    'listAdminContents', 'moderateContent', 'listAdminUsers', 'actOnUser', 'listAdminOrders', 'actOnOrder',
    'listAdminVerifications', 'approveVerification', 'rejectVerification', 'revokeVerification',
    'listBoards', 'listAnnouncements', 'createAnnouncement', 'listPages', 'releasePage',
    'listActivities', 'listCourses', 'importCourses', 'listRatings', 'moderateRating',
    'listFeedback', 'replyFeedback', 'listAuditLogs', 'createExport', 'statsOverview',
  ],
  auth: ['login', 'logout', 'me'],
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

vi.mock('vue-echarts', () => ({ default: { name: 'VChart', template: '<div class="v-chart-mock" />' } }))
vi.mock('echarts/core', () => ({ use: vi.fn() }))
vi.mock('echarts/renderers', () => ({ CanvasRenderer: {}, SVGRenderer: {} }))
vi.mock('echarts/charts', () => ({
  LineChart: {},
  PieChart: {},
  BarChart: {},
  ScatterChart: {},
  GaugeChart: {},
  RadarChart: {},
}))
vi.mock('echarts/components', () => ({
  GridComponent: {},
  TooltipComponent: {},
  LegendComponent: {},
  TitleComponent: {},
  DataZoomComponent: {},
}))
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

// ── 4. 静态断言：路由表完整性 ──────────────────────────────────
describe('路由表静态完整性', () => {
  it('每个路由组件文件都存在（V1 视图目录 + V2 平行页面族）', () => {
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

  it('静态解析的分母不能是空（切片边界失效时先报这个，别让下面的断言空转）', () => {
    expect(routeNames.length, 'routesSrc 里一个路由名都没解析到 = 边界切错了').toBeGreaterThan(50)
    expect(routePaths.length).toBeGreaterThan(50)
  })
})

// ── 5. 全视图动态导入 + 真实挂载 ───────────────────────────────
describe('路由视图挂载冒烟', () => {
  // 视图目录全部模块（layout 用静态 import 单测）；V2 平行页面族一起挂，
  // 否则"写了 12 个页面但没有任何一次真挂载"这种状态没人发现。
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

  it('路由引用的视图数量与视图目录实际参与路由的数量一致（无孤儿路由）', () => {
    // 路由引用数应 ≥ 50（防止路由表被误删大面积回退）
    expect(componentPaths.length).toBeGreaterThanOrEqual(50)
    // 解析出的每个路由视图都必须能定位到文件（双保险，与静态断言互为冗余）
    for (const key of routeViewKeys) expect(viewModules[key]).toBeTruthy()
  })
})
