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
import { capabilityGap } from './capability'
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
  // 两条都在册：页面只有一个 LOCAL_FILTER 开关（任一条没落到服务端就整页按本地筛算），
  // 但每一枚键都要各自被认领 —— 摘掉任一条登记都必须同时改掉页面的谓词与口径文案。
  { dir: 'users', key: 'GET /api/v2/admin/users#keyword', note: '不按 keyword' },
  { dir: 'users', key: 'GET /api/v2/admin/users#verification', note: 'keyword/verification' },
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
    ref: 'stateFilter', param: 'state', value: 'EXPIRED',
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
    ref: 'stateFilter', param: 'state', value: 'DELIVERED',
  },
  {
    // 课程的关键字搜的是 name/code 两列明文（掩码列不参与 LIKE），按回车才发请求
    dir: 'courses', key: 'GET /api/v2/admin/courses#keyword', api: 'listCourses',
    ref: 'keyword', param: 'keyword', value: '高等数学', watch: 'enter',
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
vi.mock('../../api/admin', () => mockAdminApi)
vi.mock('../../api/auth', () => ({ me: vi.fn(async () => ({ userId: '0197cccc-7bbb-7ccc-8ddd-eeeeffff0009' })) }))
vi.mock('element-plus', () => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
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
    expect(wrapper.vm.list.localNote.value, '不该再有本地筛选口径').toBe('')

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
    // 用户页那枚（按住的）下拉也照样钉值域：按住不等于可以随便写候选值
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
    { name: 'ORDER_STATE_DOMAIN', contract: 'AdminOrderState', values: ['CREATED', 'RESERVED', 'PAID', 'SHIPPED', 'COMPLETED', 'CANCELLED', 'CLOSED', 'ACCEPTED', 'PICKED_UP', 'DELIVERED', 'EXPIRED'] },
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
 * 用户页的两枚筛选是这一轮里唯一还留在本地的一对，而且两枚的处境不同：
 * keyword 行里就有（昵称/掩码手机号/ID 都能比），verification 行里根本没有——
 * 所以前者照常可用、后者整枚按住。这条判据钉的就是"按住的那一枚确实按住了、没被按住的没被误按"。
 */
describe('用户页：本地筛选与"两头都没事实"的那一枚', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    for (const fn of Object.values(mockAdminApi)) fn.mockResolvedValue(EMPTY_PAGE)
  })

  it('认证下拉整枚禁用，并把"行里没有这一格"的口径显示出来', async () => {
    const mod = await import('../users/index.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(wrapper.vm.VERIFICATION_HELD, '登记表里 users#verification 还在册 ⇒ 控件必须按住').toBe(true)

    // 桩件把 ElSelect 渲染成 <select> 且不声明 props，:disabled 走属性透传落在这个元素上
    const selects = wrapper.findAll('select')
    expect(selects, '用户页只该有一枚下拉（认证状态）').toHaveLength(1)
    expect(selects[0].attributes('disabled'), '能选却永远筛不出东西 = 假可用').toBeDefined()
    const note = wrapper.text()
    expect(note, '文案要指名这一格两头都没事实').toContain('两头都没有')
    expect(note).toContain('任何取值都只能筛出空集')
    wrapper.unmount()
  })

  it('关键字框没有被一起按住：那一格行里有字段，本地筛是真的筛得动的', async () => {
    const mod = await import('../users/index.vue')
    const wrapper = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const input = wrapper.find('input.v2-users__keyword')
    expect(input.exists(), '关键字框要真的渲染出来（只挂在 vm 上是死代码）').toBe(true)
    expect(input.attributes('disabled')).toBeUndefined()
    wrapper.unmount()
  })
})
