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

// vue-router 的 stub 在本文件下方与其余 mock 同处登记（上游那份），这里不留第二份：
// 同一 specifier 注册两次时后一份覆盖前一份，两份只会让人改错地方。
import {
  ACTIVITY_STATE_DOMAIN,
  ADMIN_CONTENT_KIND_DOMAIN,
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

// §32 之后没有页面再把 keyword 留在浏览器里筛：users 的 keyword 已接服务端（只搜昵称明文）。
// PAGE_GAPS 因此清空，原来的"每页必须认领一条 filter 登记"改为只校验 unclaimed 清单。

/**
 * 登记了 filter 缺口、但**没有页面来挂开关**的那一类（台账 §72）。
 *
 * §33 起该清单为空：唯一一条 stats/overview#topN 已从契约与控制器删除——它从未参与查询，
 * 留着一条"传了也没用"的说明不如让参数本身不存在。清单保留为空数组，是为了让认领关系仍可读：
 * 一旦将来又出现"服务端收了不读"的参数，这里要么挂页面开关，要么写明为什么没有控件。
 *
 * 为什么每一条都要写理由：不写理由的"没人认领"与"忘了挂开关"完全无法区分，
 * 而后者恰恰是这条判据要抓的东西。所以这里只许登记**为什么没有控件**。
 */
const UNCLAIMED_FILTER_GAPS: ReadonlyArray<{ key: string; why: string }> = []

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
    ref: 'stateFilter', param: 'state', value: 'WITHDRAWN',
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
    dir: 'users', key: 'GET /api/v2/admin/users#verification', api: 'listAdminUsers',
    ref: 'verificationFilter', param: 'verification', value: 'VERIFIED',
  },
  {
    // §32：users 的 keyword 也接进服务端，只搜 display_name 明文；手机号是 HMAC 掩码列，
    // 网关的可搜列里没有它。文本框按回车才发请求。
    dir: 'users', key: 'GET /api/v2/admin/users#keyword', api: 'listAdminUsers',
    ref: 'keyword', param: 'keyword', value: '小明', watch: 'enter',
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

  it.each(SERVER_FILTERED)('$dir：登记条目已摘、本地谓词已撤', ({ key }) => {
    expect(capabilityGap(key), '条目还在册 = 页面会退回本地筛').toBeUndefined()
  })

  it('filter 类登记必须逐条被认领：要么某张页面挂着它的开关，要么写明为什么没有页面', () => {
    const registered = allCapabilityGaps().filter((gap) => gap.kind === 'filter').map((gap) => gap.key).sort()
    const claimed: string[] = []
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
    { dir: 'announcements', values: ['', ...ANNOUNCEMENT_STATE_DOMAIN] },
    { dir: 'page-release', values: ['', ...PAGE_STATE_DOMAIN] },
    { dir: 'activities', values: ['', ...ACTIVITY_STATE_DOMAIN] },
    { dir: 'ratings', values: ['', ...RATING_STATE_DOMAIN] },
    { dir: 'feedback', values: ['', ...FEEDBACK_STATE_DOMAIN] },
    // 订单页三枚下拉：业务来源 + 二手订单 freeGift 布尔值 + 状态并集。
    // freeGift 是 OpenAPI boolean，不是 enum；true/false 必须按字面值提交，空串代表不筛。
    { dir: 'orders', values: ['', ...ORDER_BIZ_TYPE_DOMAIN, '', 'true', 'false', '', ...ORDER_STATE_DOMAIN] },
    // 用户页两枚下拉：认证状态（§70 起走服务端筛选）+ 账号状态（契约 status 三格，本地骨架筛）
    // 值域对不对与它走不走服务端是两件事，照样钉死渲染出来的 option。
    { dir: 'users', values: ['', ...VERIFICATION_STATUS_DOMAIN, '', 'ACTIVE', 'DISABLED', 'DELETED'] },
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

  it('orders：免费赠送 false 作为布尔筛选传给服务端，并自动限定 SECONDHAND', async () => {
    mockAdminApi.listAdminOrders.mockResolvedValue(EMPTY_PAGE)
    const mod = await import('../orders/index.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()

    wrapper.vm.freeGiftFilter = 'false'
    await flushPromises()

    expect(mockAdminApi.listAdminOrders).toHaveBeenLastCalledWith(expect.objectContaining({
      bizType: 'SECONDHAND',
      freeGift: false,
    }))
    wrapper.unmount()
  })

  it('content-review：状态筛已按钮排化，契约筛选项渲染值与契约枚举逐字相等（日期预设另组）', async () => {
    // 2026-11-28：内容审核筛选从下拉改为按钮排（运营反馈：下拉要两次点击才换一档）。
    // 2026-12-20：新增「发帖日期」预设行（all/today/yesterday/last7/last30/custom，不是契约枚举值域）；
    // 其余状态/置顶/类型/机审四行仍按契约值域逐字渲染，每行首枚是空串"全部"。
    const mod = await import('../content-review/index.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const rendered = wrapper.findAll('.el-radio-button')
      .filter((item) => item.element.closest('[data-test="date-filter-row"]') === null)
      .map((item) => item.attributes('value') ?? '')
    expect(rendered, '多一枚 = 编了一个服务端收不下的值；少一枚 = 有一个真值筛不出来').toEqual([
      '', ...CONTENT_STATE_DOMAIN,
      '', 'pinned', 'unpinned',
      '', ...ADMIN_CONTENT_KIND_DOMAIN,
      '', 'RISKY', 'ERROR', 'PASS', 'NONE',
    ])
    // 每一枚都得有文案：值原样当标签看，就是"这一格还没翻译"。
    for (const item of wrapper.findAll('.el-radio-button')) {
      expect((item.text() || '').trim(), 'content-review 有一枚筛选按钮没有文案').not.toBe('')
    }
    expect(wrapper.find('[data-test="date-filter-row"]').findAll('.el-radio-button')
      .map((item) => item.attributes('value'))).toEqual(['all', 'today', 'yesterday', 'last7', 'last30', 'custom'])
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
    { name: 'ORDER_BIZ_TYPE_DOMAIN', contract: 'AdminOrderRecord.bizType', values: ['SECONDHAND', 'ERRAND', 'VIP'] },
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
 * 用户页那两枚筛选现在都交给服务端：keyword 只搜 display_name 明文（§32），
 * verification 由 §70 的跨表推导值支撑。这一组判据钉的是**不许在浏览器里再筛一遍**——
 * 双层筛选会把"服务端筛错了"这件事藏起来，而那一层已经没有任何理由存在。
 */
describe('用户页：认证与关键字都走服务端筛选', () => {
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
    // 两枚下拉：第一枚认证状态（§70 服务端筛选），第二枚账号状态（2026-10-17 本地骨架筛）。
    expect(selects, '用户页应有两枚下拉：认证状态 + 账号状态').toHaveLength(2)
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

    // 反向对照：keyword 也不再在浏览器里筛（§32 已接服务端），改值不会当场少行；
    // 只有回车才重打服务端。
    wrapper.vm.keyword = '小明'
    await flushPromises()
    expect(wrapper.vm.list.rows.value, '关键字不许再叠一层本地筛').toHaveLength(2)
    wrapper.unmount()
  })
})
