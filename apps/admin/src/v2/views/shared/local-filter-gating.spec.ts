/**
 * 列表筛选的两道闸自检：登记表驱动（在册 ⇒ 页面必须挂本地谓词并说明），
 * 以及反向的那一半（条目已摘 ⇒ 参数必须真的进服务端查询、下拉里的值必须是契约值域）。
 *
 * 一页一条规矩：只要页面挂了本地谓词，就必须由 shared/capability.ts 的 `filter` 类条目驱动；
 * 反过来，条目被删（= W1 把那条筛选接进 SQL）时本地谓词必须一起撤掉，
 * 且换筛选要真的重新打服务端——少这一条断言，把下拉框接成摆设也能全绿。
 *
 * 台账 §69 给这张表加了第二层：**每枚 option 的 value 必须等于契约枚举**。
 * 之前六条路由里有四条的下拉是照手感敲的（activities 的 PUBLISHED/OFFLINE、feedback 的 RESOLVED/REJECTED、
 * ratings 的 REMOVED、announcements 的 OFFLINE），参数进 SQL 之后这些值不再是"本地蒙对"，
 * 而是把一个筛不中的空页摆给管理员。光读页面暴露的数组不够（数组在、模板没渲染它也是绿），
 * 所以这里读渲染出来的 `<option>`。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { allCapabilityGaps, capabilityGap } from './capability'

// 这张闸按目录动态 import 页面并裸挂载（不装 router），而 users 页在 onMounted 里读
// route.query.userId 解深链。没有这层 stub 时 useRoute() 拿到 undefined：716 条断言全过，
// 却留 5 条 Unhandled Rejection 把 vitest 判红——「passed 行数」在这一案上是瞎的。
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() }),
  useRoute: () => ({ query: {}, params: {}, path: '/v2/users' }),
}))
import {
  ACTIVITY_STATE_DOMAIN,
  ANNOUNCEMENT_STATE_DOMAIN,
  AUDIT_FILTER_STATE_DOMAIN,
  CONTENT_STATE_DOMAIN,
  FEEDBACK_STATE_DOMAIN,
  ORDER_BIZ_TYPE_DOMAIN,
  ORDER_STATE_DOMAIN,
  PAGE_STATE_DOMAIN,
  RATING_STATE_DOMAIN,
  VERIFICATION_STATUS_DOMAIN,
} from './format'

const PAGE_GAPS: ReadonlyArray<{ dir: string; key: string; note: string }> = [
  // 今天只剩 users 一条，而且是"决定长期留着"的那一条（掩码列不许 LIKE）：
  // 页面只有一个 LOCAL_FILTER 开关，但每一枚键都要各自被认领 ——
  // 摘掉任一条登记都必须同时改掉页面的谓词与口径文案。
  { dir: 'users', key: 'GET /api/v2/admin/users#keyword', note: '不按 keyword' },
]

/**
 * 登记了 filter 缺口、但**没有页面来挂开关**的那一类（台账 §72）。
 *
 * 为什么允许存在：filter 类的语义是"这一枚查询参数服务端不参与查询"，与"有没有页面"是两件事。
 * stats/overview 的数据看板页（dashboard）已建并消费 totals/tenants，但 topN 这枚参数本身
 * 服务端不消费——不给它登记，门禁 G 段就只能报红，而红在这里的唯一出路会变成"偷偷把这枚参数
 * 从契约里删掉"，那是把未决口径抹平，不是解决。
 *
 * 为什么每一条都要写理由：不写理由的"没人认领"与"忘了挂开关"完全无法区分，
 * 而后者恰恰是这条判据要抓的东西。所以这里只许登记**为什么没有控件**。
 */
const UNCLAIMED_FILTER_GAPS: ReadonlyArray<{ key: string; why: string }> = [
  {
    key: 'GET /api/v2/admin/stats/overview#topN',
    why: '看板页（dashboard）已消费 totals/tenants，但这枚参数服务端不参与查询、跨校集合口径未决 ⇒ 没有控件可挂，也不许由页面替筛',
  },
]

/**
 * 已经服务端化的每一条筛选：[页面目录, 已摘的登记键, api 函数, 页面上的 ref, 发出去的查询参数名,
 * 一个合法值, 触发方式]。合法值一律取自契约值域，避免测试自己又编一枚。
 *
 * `how` 不是可有可无的装饰：文本框按回车才搜（`watch:'enter'`），每敲一个字打一次服务端会把
 * 列表打成请求风暴；下拉是改值即搜。两种都要证明"参数真的跟着请求走"。
 */
const SERVER_FILTERED: ReadonlyArray<{
  dir: string; key: string; api: string; ref: string; param: string; value: string; watch?: 'enter'
}> = [
  {
    dir: 'activities', key: 'GET /api/v2/admin/activities#state', api: 'listActivities',
    ref: 'stateFilter', param: 'state', value: 'OPEN',
  },
  {
    dir: 'announcements', key: 'GET /api/v2/admin/announcements#state', api: 'listAnnouncements',
    ref: 'stateFilter', param: 'state', value: 'COMPLETED_AUTO',
  },
  {
    dir: 'feedback', key: 'GET /api/v2/admin/feedback#state', api: 'listFeedback',
    ref: 'stateFilter', param: 'state', value: 'HANDLING',
  },
  {
    dir: 'page-release', key: 'GET /api/v2/admin/pages#state', api: 'listPages',
    ref: 'stateFilter', param: 'state', value: 'ARCHIVED',
  },
  {
    dir: 'ratings', key: 'GET /api/v2/admin/ratings#state', api: 'listRatings',
    ref: 'stateFilter', param: 'state', value: 'HIDDEN',
  },
  {
    dir: 'content-review', key: 'GET /api/v2/admin/contents#state', api: 'listAdminContents',
    ref: 'stateFilter', param: 'state', value: 'UNDER_REVIEW',
  },
  {
    // 订单是两台状态机共用一列：bizType 与 state 两枚都得真的进查询，少一枚就只剩一半事实
    dir: 'orders', key: 'GET /api/v2/admin/orders#bizType', api: 'listAdminOrders',
    ref: 'bizTypeFilter', param: 'bizType', value: 'ERRAND',
  },
  {
    dir: 'orders', key: 'GET /api/v2/admin/orders#bizType', api: 'listAdminOrders',
    ref: 'stateFilter', param: 'state', value: 'DELIVERED_AWAITING_CONFIRMATION',
  },
  {
    // 课程的关键字搜的是 name/code 两列明文（掩码列不参与 LIKE），按回车才发请求
    dir: 'courses', key: 'GET /api/v2/admin/courses#keyword', api: 'listCourses',
    ref: 'keyword', param: 'keyword', value: '高等数学', watch: 'enter',
  },
  {
    // 用户页的认证那一枚：§70 之前它能选、能改，但谓词拿一个行里根本不存在的字段比，
    // 任何取值都只能筛出空集。现在这一格由服务端 coalesce 出来（六格恒有值），改值即重新打服务端。
    // 同页的 keyword 仍在本地筛——两枚的处境不同，所以这里只钉 verification 这一枚。
    dir: 'users', key: 'GET /api/v2/admin/users#verification', api: 'listAdminUsers',
    ref: 'verificationFilter', param: 'verification', value: 'VERIFIED',
  },
]

const mockAdminApi = {
  listActivities: vi.fn(),
  listAnnouncements: vi.fn(),
  createAnnouncement: vi.fn(),
  listAdminContents: vi.fn(),
  moderateContent: vi.fn(),
  listCourses: vi.fn(),
  importCourses: vi.fn(),
  listFeedback: vi.fn(),
  replyFeedback: vi.fn(),
  listAdminOrders: vi.fn(),
  actOnOrder: vi.fn(),
  listPages: vi.fn(),
  releasePage: vi.fn(),
  listRatings: vi.fn(),
  moderateRating: vi.fn(),
  listAdminUsers: vi.fn(),
  actOnUser: vi.fn(),
}
// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

vi.mock('../../api/admin', () => mockAdminApi)
vi.mock('../../api/auth', () => ({ me: vi.fn(async () => ({ userId: '0197cccc-7bbb-7ccc-8ddd-eeeeffff0009' })) }))
vi.mock('element-plus', () => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

// 与 users/index.spec.ts 同一套 vue-router mock 口径：用户页 onMounted 链上要读
// route.query.userId 解深链（档案抽屉），没有路由上下文时 useRoute() 返回 undefined，
// 那一次 TypeError 会从 onMounted 的异步链里飘成 unhandled rejection —— 用例照样绿、
// 进程退出码却是 1。这里缺省 query 为空 = 没有深链，正合本文件只测筛选的口径。
const mockRouterPush = vi.fn()
const mockRoute = { query: {} as Record<string, unknown> }
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: mockRouterPush }),
  useRoute: () => mockRoute,
}))

const EMPTY_PAGE = { items: [], nextCursor: null, hasMore: false }

describe('本地筛选开关（登记表驱动）', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    for (const fn of Object.values(mockAdminApi)) fn.mockResolvedValue(EMPTY_PAGE)
  })

  it.each(PAGE_GAPS)('$dir 依赖的键在册且是 filter 类', ({ key }) => {
    const gap = capabilityGap(key)
    expect(gap, `登记表里没有 ${key}：页面会把本地筛选挂在一个没人认领的键上`).toBeDefined()
    expect(gap?.kind).toBe('filter')
  })

  it.each(PAGE_GAPS)('$dir：LOCAL_FILTER 为真并给出与服务端事实一致的说明', async ({ dir, note }) => {
    const mod = await import(`../${dir}/index.vue`)
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(wrapper.vm.LOCAL_FILTER).toBe(true)
    expect(wrapper.vm.list.localNote.value).toContain('本地筛选')
    expect(wrapper.vm.list.localNote.value).toContain(note)
    wrapper.unmount()
  })

  it.each(SERVER_FILTERED)('$dir：登记条目已摘、本地谓词已撤', ({ key }) => {
    expect(capabilityGap(key), '条目还在册 = 页面会退回本地筛').toBeUndefined()
  })

  it('filter 类登记必须逐条被认领：要么某张页面挂着它的开关，要么写明为什么没有页面', () => {
    const registered = allCapabilityGaps().filter((gap) => gap.kind === 'filter').map((gap) => gap.key).sort()
    expect(registered, '一枚 filter 类登记都没有 = 这条判据开始空转').not.toHaveLength(0)
    const claimed = PAGE_GAPS.map((gap) => gap.key)
    const unclaimed = UNCLAIMED_FILTER_GAPS.map((gap) => gap.key)
    // 两份名单重叠 = "没人认领"那一格里其实有页面在挂开关，认领关系就此变成读不出来的东西
    expect(claimed.filter((key) => unclaimed.includes(key)), '同一枚键既被页面认领又登记为"没有页面"')
      .toEqual([])
    expect(registered, '登记表与认领清单不一致：多出来的那条没人挂开关也没写理由，少掉的那条页面会退回本地筛')
      .toEqual([...claimed, ...unclaimed].sort())
    for (const gap of UNCLAIMED_FILTER_GAPS) {
      expect(gap.why.length, `${gap.key} 没写"为什么没有页面"`).toBeGreaterThan(8)
      // 没人认领的那一条，notice 必须自己就说清"传了也没用"——它是这条缺口唯一的对外表述
      expect(capabilityGap(gap.key)?.notice, `${gap.key} 的文案没落在登记表里`).toBeDefined()
    }
  })

  /**
   * 每一枚服务端化的筛选都要**真的重新打一次服务端**，而且带的是那枚参数。
   * 少这一条断言，把下拉接成一个纯摆设（改值不发请求）也能全绿 —— 台账 §45 就是这么被蒙过去的。
   */
  it.each(SERVER_FILTERED)('$dir：改 $param 会带着它重新打服务端', async ({ dir, api, ref, param, value, watch: how }) => {
    const mod = await import(`../${dir}/index.vue`)
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const apiFn = mockAdminApi[api as keyof typeof mockAdminApi]
    const before = apiFn.mock.calls.length
    // 口径文案可以还在（同一页可能有另一枚参数仍在本地筛，例如 users 的 keyword），
    // 但**不许再提这一枚参数**：提了就是页面仍按它在浏览器里筛。
    expect(wrapper.vm.list.localNote.value, `${param} 仍被说成本地筛选`).not.toContain(param)

    wrapper.vm[ref as 'stateFilter'] = value
    await flushPromises()
    if (how === 'enter') {
      // 只改值不该发请求：文本框每敲一个字打一次服务端会把列表打成请求风暴，回车才是"提交这次搜索"
      expect(apiFn.mock.calls.length, `改 ${param} 没回车就发请求`).toBe(before)
      await wrapper.find('input').trigger('keyup', { key: 'Enter', code: 'Enter' })
      await flushPromises()
    }

    expect(apiFn.mock.calls.length, `改 ${param} 没重新打服务端 = 那枚控件是摆设`).toBe(before + 1)
    expect(apiFn).toHaveBeenLastCalledWith(expect.objectContaining({ [param]: value }))
    wrapper.unmount()
  })
})

describe('下拉里的值 = 契约值域（台账 §69）', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    for (const fn of Object.values(mockAdminApi)) fn.mockResolvedValue(EMPTY_PAGE)
  })

  /** 每个页面渲染出来的 option 序列（第一项是"全部状态/全部业务"，value 为空串）。 */
  const PARITY: ReadonlyArray<{ dir: string; values: string[] }> = [
    { dir: 'content-review', values: ['', ...CONTENT_STATE_DOMAIN] },
    { dir: 'announcements', values: ['', ...ANNOUNCEMENT_STATE_DOMAIN] },
    { dir: 'page-release', values: ['', ...PAGE_STATE_DOMAIN] },
    { dir: 'activities', values: ['', ...ACTIVITY_STATE_DOMAIN] },
    { dir: 'ratings', values: ['', ...RATING_STATE_DOMAIN] },
    { dir: 'feedback', values: ['', ...FEEDBACK_STATE_DOMAIN] },
    // 订单页有两枚下拉：业务来源 + 状态并集
    { dir: 'orders', values: ['', ...ORDER_BIZ_TYPE_DOMAIN, '', ...ORDER_STATE_DOMAIN] },
    // 用户页那枚（§70 起走服务端筛选）下拉也照样钉值域：值域对不对与它走不走服务端是两件事
    { dir: 'users', values: ['', ...VERIFICATION_STATUS_DOMAIN] },
  ]

  it.each(PARITY)('$dir：渲染出的 option 与契约枚举逐字相等', async ({ dir, values }) => {
    const mod = await import(`../${dir}/index.vue`)
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const rendered = wrapper.findAll('option').map((item) => item.attributes('value') ?? '')
    expect(rendered, '多一枚 = 编了一个服务端收不下的值；少一枚 = 有一个真值筛不出来').toEqual(values)
    // 每一枚都得有中文说明：值原样当标签看，就是"这一格还没翻译"
    for (const item of wrapper.findAll('option')) {
      const label = item.attributes('label') ?? ''
      expect(label, `${dir} 有一枚 option 没有标签`).not.toBe('')
    }
    wrapper.unmount()
  })

  it('内容六态里没有 FOLDED/PENDING_REVIEW：折叠是标志位、待审在公开读路径才折叠', () => {
    expect(CONTENT_STATE_DOMAIN).not.toContain('FOLDED')
    expect(CONTENT_STATE_DOMAIN).not.toContain('PENDING_REVIEW')
    expect(CONTENT_STATE_DOMAIN).toContain('UNDER_REVIEW')
    expect(ORDER_STATE_DOMAIN).not.toContain('REFUNDING')
    expect(ANNOUNCEMENT_STATE_DOMAIN).not.toContain('OFFLINE')
  })
})

/**
 * 值域的**字面量副本**（照 openapi.yaml 抄一份，不 import 被测数组）。
 *
 * 为什么非要再抄一份：上面 PARITY 那组判据拿的是 `format.ts` 里的同一枚数组 ——
 * 页面渲染与断言同源 ⇒ 数组自己少一格它看不见（本轮 16 条变异里唯一活着回来的那条
 * 就是这个形状：删掉 CONTENT 的 HIDDEN，PARITY 两边一起变短，照样绿）。
 * 门禁 F 段判的是"契约 ⇄ 数组"，但它跑在 CI 的另一个作业里；这里让 vitest 也能独立
 * 抓住同一件事，两侧都红才说明这一格真的没人管。
 */
describe('值域数组 = 契约上的字面量副本', () => {
  const ARRAYS: Record<string, readonly string[]> = {
    CONTENT_STATE_DOMAIN,
    ANNOUNCEMENT_STATE_DOMAIN,
    PAGE_STATE_DOMAIN,
    ACTIVITY_STATE_DOMAIN,
    FEEDBACK_STATE_DOMAIN,
    RATING_STATE_DOMAIN,
    ORDER_STATE_DOMAIN,
    ORDER_BIZ_TYPE_DOMAIN,
    AUDIT_FILTER_STATE_DOMAIN,
    VERIFICATION_STATUS_DOMAIN,
  }

  /** 逐条抄自 packages/api-contract/openapi.yaml 的 components.schemas（顺序也是契约的顺序）。 */
  const LITERALS: ReadonlyArray<{ name: string; contract: string; values: string[] }> = [
    { name: 'CONTENT_STATE_DOMAIN', contract: 'AdminContentState', values: ['DRAFT', 'UNDER_REVIEW', 'PUBLISHED', 'HIDDEN', 'DELETED', 'ARCHIVED'] },
    { name: 'ANNOUNCEMENT_STATE_DOMAIN', contract: 'AdminAnnouncementState', values: ['DRAFT', 'PUBLISHED', 'EXPIRED', 'WITHDRAWN'] },
    { name: 'PAGE_STATE_DOMAIN', contract: 'AdminPageState', values: ['DRAFT', 'PUBLISHED', 'ARCHIVED'] },
    { name: 'ACTIVITY_STATE_DOMAIN', contract: 'AdminActivityState', values: ['DRAFT', 'OPEN', 'FULL', 'CLOSED', 'CANCELLED', 'SETTLED'] },
    { name: 'FEEDBACK_STATE_DOMAIN', contract: 'AdminFeedbackState', values: ['OPEN', 'HANDLING', 'CLOSED'] },
    { name: 'RATING_STATE_DOMAIN', contract: 'AdminRatingState', values: ['PUBLISHED', 'HIDDEN', 'DELETED'] },
    { name: 'ORDER_STATE_DOMAIN', contract: 'AdminOrderState', values: ['CREATED', 'RESERVED', 'PAID', 'SHIPPED', 'COMPLETED', 'CANCELLED', 'CLOSED', 'UNPAID', 'ACCEPTED', 'PICKED_UP', 'DELIVERED_AWAITING_CONFIRMATION', 'COMPLETED_MANUAL', 'COMPLETED_AUTO', 'COMPLETED_ADMIN', 'DISPUTED', 'POST_COMPLETION_DISPUTE'] },
    { name: 'ORDER_BIZ_TYPE_DOMAIN', contract: 'AdminOrderRecord.bizType', values: ['SECONDHAND', 'ERRAND'] },
    { name: 'AUDIT_FILTER_STATE_DOMAIN', contract: 'AdminAuditFilterState', values: ['APPLIED', 'DENIED', 'UNKNOWN'] },
    { name: 'VERIFICATION_STATUS_DOMAIN', contract: 'VerificationStatus', values: ['UNVERIFIED', 'PENDING', 'VERIFIED', 'REJECTED', 'EXPIRED', 'REVOKED'] },
  ]

  it('副本清单与数组清单同样长（有人加了一枚数组却忘了抄副本 = 这条判据开始漏判）', () => {
    expect(Object.keys(ARRAYS).sort()).toEqual(LITERALS.map((item) => item.name).sort())
  })

  it.each(LITERALS)('$name 与契约 $contract 逐字逐序相等', ({ name, values }) => {
    expect([...ARRAYS[name]], `${name} 与契约上的字面量不一致`).toEqual(values)
  })
})

/**
 * 用户页那两枚筛选现在分属两侧：keyword 仍在浏览器里筛（掩码列不许 LIKE，是决定留下的那条），
 * verification 交给服务端（§70 给了它事实源）。这一组判据钉的就是"该放的放了、该留的还留着"，
 * 尤其是**不许在浏览器里再按 verification 筛一遍**——双层筛选会把"服务端筛错了"这件事藏起来，
 * 而那一层已经没有任何理由存在。
 */
describe('用户页：认证走服务端筛选、关键字仍走本地', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    for (const fn of Object.values(mockAdminApi)) fn.mockResolvedValue(EMPTY_PAGE)
  })

  const row = (userId: string, nickname: string, verification: string) => ({
    userId, tenantId: '101', nickname, phone: '138****0001', role: 'STUDENT',
    verification, status: 'ACTIVE', registeredAt: '2026-03-01T08:30:00Z',
  })
  const TWO_ROWS = {
    items: [row('0197cccc-7bbb-7ccc-8ddd-eeeeffff0001', '小明', 'VERIFIED'),
      row('0197cccc-7bbb-7ccc-8ddd-eeeeffff0002', '小红', 'PENDING')],
    nextCursor: null, hasMore: false,
  }

  it('认证下拉已经放开：登记表里那条已摘，页面也不再宣称"这一格两头没事实"', async () => {
    const mod = await import('../users/index.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(wrapper.vm.VERIFICATION_HELD, '页面不该再留这个开关：条目已摘').toBeUndefined()

    // 桩件把 ElSelect 渲染成 <select> 且不声明 props，:disabled 若还在就走属性透传落在这个元素上
    const selects = wrapper.findAll('select')
    expect(selects, '用户页只该有一枚下拉（认证状态）').toHaveLength(1)
    expect(selects[0].attributes('disabled'), '这一格有事实源了还按住 = 页面比服务端旧').toBeUndefined()
    expect(wrapper.text()).not.toContain('两头都没有')
    wrapper.unmount()
  })

  it('换认证状态会重新打服务端，但已加载的行不在浏览器里再筛一遍', async () => {
    mockAdminApi.listAdminUsers.mockResolvedValue(TWO_ROWS)
    const mod = await import('../users/index.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()

    wrapper.vm.verificationFilter = 'VERIFIED'
    await flushPromises()
    expect(mockAdminApi.listAdminUsers).toHaveBeenLastCalledWith(expect.objectContaining({ verification: 'VERIFIED' }))
    expect(wrapper.vm.list.rows.value).toHaveLength(2)

    // 正向对照：keyword 那一条仍然真的在本地筛（把它也摘掉就等于宣称服务端参与了，而它没有）
    wrapper.vm.keyword = '小明'
    await flushPromises()
    expect(wrapper.vm.list.rows.value).toHaveLength(1)
    wrapper.unmount()
  })
})
