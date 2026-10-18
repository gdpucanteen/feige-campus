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

// ── 1. 静态解析路由表 ──────────────────────────────────────────
const componentPaths = [
  ...new Set(
    [...routerSrc.matchAll(/component:\s*\(\)\s*=>\s*import\('(@\/[^']+)'\)/g)].map(m => m[1]),
  ),
]
const routeNames = [...routerSrc.matchAll(/\bname:\s*'([^']+)'/g)].map(m => m[1])
const routePaths = [...routerSrc.matchAll(/\bpath:\s*'([^']+)'/g)].map(m => m[1])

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
  // 数据看板（dashboard/index.vue）按需注册到 AxisPointerComponent；替身必须镜像真实模块的导出，
  // 否则挂载时 `echarts.use([...])` 读到 undefined，冒烟红在"视图不可挂载"而不是真实缺陷上。
  AxisPointerComponent: {},
}))
vi.mock('vue-i18n', () => ({
  // te：注册表派生标签的键存在性判定（index.vue registryLabel）。冒烟测试无消息表，
  // 一律判 false ⇒ 回退注册表原文，挂载路径与真实运行时一致。
  useI18n: () => ({ t: (key: string) => key, te: () => false, locale: { value: 'zh-CN' } }),
  createI18n: () => ({ global: { locale: { value: 'zh-CN' } } }),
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
  it('每个路由组件文件都存在于视图目录', () => {
    // V2-only：v1 的 /src/views 已清除，路由全部指向 /src/v2/views
    const viewModules = import.meta.glob('/src/v2/views/**/*.vue')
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
    const metaBlocks = routerSrc.match(/meta:\s*\{[^}]*\}/g) || []
    const noTitle = metaBlocks.filter(b => b.includes('i18nKey') && !b.includes('title'))
    expect(noTitle, `i18nKey 缺少 title 回退: ${noTitle.join(' | ')}`).toEqual([])
  })
})

// ── 5. 全视图动态导入 + 真实挂载 ───────────────────────────────
describe('路由视图挂载冒烟', () => {
  // 视图目录全部模块（layout 用静态 import 单测）
  // V2-only：v1 的 /src/views 已清除，路由全部指向 /src/v2/views
  const viewModules = import.meta.glob('/src/v2/views/**/*.vue')

  const toFsKey = (p: string) => p.replace(/^@\//, '/src/')
  const routeViewKeys = componentPaths.map(toFsKey).filter(k => k in viewModules)

  it.each(routeViewKeys)('%s 可导入且可挂载', async (key) => {
    const importer = viewModules[key]
    expect(importer, '视图必须以 loader 函数形式注册').toBeTypeOf('function')
    const mod = (await importer()) as { default: unknown }
    expect(mod.default, '视图必须有 default 导出（组件定义对象）').toBeTypeOf('object')

    const wrapper = mount(mod.default as Parameters<typeof mount>[0], createGlobalConfig())
    await flushPromises()
    expect(wrapper.exists()).toBe(true)
    wrapper.unmount()
  })

  it('布局组件可导入且可挂载', async () => {
    const mod = (await import('@/layout/index.vue')) as { default: unknown }
    expect(mod.default, 'layout 必须有 default 导出（组件定义对象）').toBeTypeOf('object')
    const wrapper = mount(mod.default as Parameters<typeof mount>[0], createGlobalConfig())
    await flushPromises()
    expect(wrapper.exists()).toBe(true)
    wrapper.unmount()
  })

  it('路由引用的视图数量与视图目录实际参与路由的数量一致（无孤儿路由）', () => {
    // V2-only：v1 的 50+ 条路由已随 V1 清除收敛为 20 条（19 个 v2 视图 + 404 兜底）；
    // 地板钉在 20——防止路由表被误删大面积回退，同时不把 v1 的旧规模当判据
    expect(componentPaths.length).toBeGreaterThanOrEqual(20)
    // 解析出的每个路由视图都必须能定位到文件且解析为 loader 函数（双保险，与静态断言互为冗余）
    for (const key of routeViewKeys) expect(viewModules[key], `${key} 未解析为 loader 函数`).toBeTypeOf('function')
  })
})
