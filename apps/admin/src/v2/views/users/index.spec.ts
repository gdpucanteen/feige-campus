/**
 * 用户管理页（V2）交互测试。
 *
 * 钉住的是这个页面最容易自欺的三处：
 *  1) 服务端未装配的四个账号动作必须**拦住**（不开弹窗、不发请求），而不是发出去收 5xx；
 *  2) 列表筛选的口径必须如实：keyword 走服务端（只搜昵称明文），账号状态/注册范围仍在已加载行上筛，
 *     页面必须把"本地筛选"说明显示出来（否则管理员会把"未过滤"读成"已过滤"）；
 *  3) 回执文案两种形状都要如实：服务端现在会带 auditLogId（显示"审计 <id>"），
 *     缺字段的老回执则显示"未回填"——两种都不许拼出 undefined。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type UserRow = Schemas['AdminUserRecord']
type ContentRow = Schemas['AdminContentRecord']

const mockAdminApi = {
  listAdminUsers: vi.fn(),
  actOnUser: vi.fn(),
  muteUser: vi.fn(),
  unmuteUser: vi.fn(),
  blacklistUser: vi.fn(),
  unblacklistUser: vi.fn(),
  listAdminContents: vi.fn(),
  getAdminContent: vi.fn(),
  // 档案详情：深链且本页没有该行时唯一的服务端事实源（V69 补格后的双源兜底）。
  getAdminUserDetail: vi.fn(),
  // 手动认证（线下窗口）：未认证账号的放行入口。
  grantAdminUserVerification: vi.fn(),
  // 档案内的订单/跑腿详情（订单工作台与跑腿处置详情的同一投影）。
  getAdminOrderDetail: vi.fn(),
  getAdminErrandOrder: vi.fn(),
  listUserSanctions: vi.fn(),
  previewUserSanction: vi.fn(),
  createUserSanction: vi.fn(),
  revokeUserSanction: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

// 档案抽屉（V69）：/v2/users?userId=… 深链进来开抽屉；抽屉内「去审核」跳 /v2/contents
const mockRouterPush = vi.fn()
const mockRoute = { query: {} as Record<string, unknown> }
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: mockRouterPush }),
  useRoute: () => mockRoute,
}))

/** 页面拉 /auth/me 只为认出"本人那一行"（服务端拒绝对自己封禁/解封）；不 mock 就是在测试里真发一次请求。
 *  myPermissions 供 shared/permissions 的 V72 有效权限闸使用（fail-closed 用例专门注入失败）。 */
const mockAuthApi = { me: vi.fn(), myPermissions: vi.fn() }
vi.mock('../../api/auth', () => mockAuthApi)
const ADMIN_ID = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00ff'

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()

function row(overrides: Partial<UserRow> = {}): UserRow {
  return {
    userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    tenantId: '101',
    nickname: '小明',
    phone: '138****1111',
    role: 'STUDENT',
    // 契约把这一格列为必发（§70：网关 coalesce 出来，恒有值）⇒ 夹具必须与契约同形。
    // 少了它不只是 vue-tsc 会红：本地筛选那条用例还会把"行里没有这一格"当成前提测出来。
    verification: 'VERIFIED',
    status: 'ACTIVE',
    registeredAt: '2026-09-01T02:30:00Z',
    ...overrides,
  }
}

function pageBody(items: UserRow[], extra: { nextCursor?: string | null; hasMore?: boolean } = {}): Schemas['AdminUserListResponse'] {
  return { items, nextCursor: extra.nextCursor ?? null, hasMore: extra.hasMore ?? false }
}

function receipt(overrides: Partial<Schemas['AdminActionReceipt']> = {}): Schemas['AdminActionReceipt'] {
  const base = {
    receiptId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00aa',
    action: 'DISABLE',
    state: 'APPLIED',
    occurredAt: '2026-09-20T02:30:00Z',
  } as unknown as Schemas['AdminActionReceipt']
  return { ...base, ...overrides }
}

function failure(code: string, message: string): V2ApiError {
  return new V2ApiError({
    code, number: 10_008, httpStatus: 503, message, traceId: 'tr-5', retryable: false, details: {}, envelope: true,
  })
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig({
    stubs: {
      // 档案抽屉按 modelValue 条件渲染：关着时不往 DOM 里漏按钮，既有按住/放开断言才不被污染
      ElDrawer: defineComponent({
        props: { modelValue: Boolean, title: String, size: String },
        emits: ['update:modelValue'],
        template: '<aside v-if="modelValue" class="el-drawer-stub"><slot /></aside>',
      }),
    },
  }))
  await flushPromises()
  return wrapper
}

beforeEach(async () => {
  // resetAllMocks 而不是 clearAllMocks：一次性的 mockResolvedValueOnce 队列会跨用例泄漏，
  // 上一个用例没消费完的队列会把下一个用例的失败注入变成成功。
  vi.resetAllMocks()
  mockRoute.query = {}
  // 权限单例是模块级状态：不复位的话上一个用例的 loaded/keys 会泄漏进下一个用例。
  // 动态 import（静态 import 会在 mockAuthApi 初始化前触发 api/auth 的 mock 工厂，直接 ReferenceError）。
  const { resetPermissions } = await import('../../shared/permissions')
  resetPermissions()
  mockAdminApi.listAdminUsers.mockResolvedValue(pageBody([row()]))
  mockAdminApi.actOnUser.mockResolvedValue(receipt())
  mockAdminApi.muteUser.mockResolvedValue(receipt())
  mockAdminApi.unmuteUser.mockResolvedValue(receipt())
  mockAdminApi.blacklistUser.mockResolvedValue(receipt())
  mockAdminApi.unblacklistUser.mockResolvedValue(receipt())
  mockAdminApi.listAdminContents.mockResolvedValue({
    items: [] as ContentRow[],
    nextCursor: null,
    hasMore: false,
  })
  mockAdminApi.getAdminContent.mockResolvedValue({
    id: '0197cccc-7bbb-7ccc-8ddd-eeeeffff0003',
    kind: 'POST',
    moderationState: 'UNDER_REVIEW',
    title: '帖子全文标题',
    body: '帖子全文正文',
    media: [],
    createdAt: '2026-09-18T02:30:00Z',
  })
  // 缺省让档案详情"读得到"：深链用例要证明的是双源兜底能合成一行，
  // 读失败的分支由那条专门用例自己注入 reject。
  mockAdminApi.getAdminUserDetail.mockResolvedValue({
    userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0999',
    tenantId: '101',
    displayName: '远端用户',
    banned: false,
    banReason: null,
    mutedUntil: null,
    muteReason: null,
    registeredAt: '2026-09-01T02:30:00Z',
    lastActiveAt: null,
    mutedNow: false,
    role: 'STUDENT',
    verification: 'UNVERIFIED',
  })
  mockAdminApi.listUserSanctions.mockResolvedValue({
    items: [], nextCursor: null, hasMore: false,
    actions: [{ key: 'forum.post.normal', label: '普通帖', unverified: 'CONDITIONAL', verified: 'CONDITIONAL',
      requirements: '发布动作生效' }],
  })
  // 缺省让"当前登录者"是另一个账号，免得既有用例被 self 闸门按住
  mockAuthApi.me.mockResolvedValue({ userId: ADMIN_ID })
  // 缺省让权限拉取失败（fail-closed 基线）：专门用例自行注入 resolved 值
  mockAuthApi.myPermissions.mockRejectedValue(new Error('permissions fetch failed (default)'))
})

describe('用户管理页（V2）', () => {
  it('uses the sanctions history endpoint action catalog and keeps missing action write permission visible', async () => {
    mockRoute.query = { userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001' }
    mockAuthApi.myPermissions.mockResolvedValue({ keys: ['users.sanctions.read', 'users.sanctions.manage'],
      permissions: [], source: 'CUSTOM' })
    const wrapper = await mountPage()
    const openSanctions = wrapper.findAll('button').find(button => button.text().includes('校级处分'))
    expect(openSanctions).toBeDefined()
    await openSanctions!.trigger('click')
    await flushPromises()

    expect(mockAdminApi.listUserSanctions).toHaveBeenCalledWith(expect.any(String), { limit: 1 }, { skipCache: true })
    expect(wrapper.text()).toContain('普通帖')
    expect(wrapper.text()).toContain('缺少此动作权限')
    expect(wrapper.get('input[type="checkbox"]').attributes('disabled')).toBeDefined()
  })

  it('首屏：只带契约声明的查询参数，limit 走客户端缺省', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAdminUsers).toHaveBeenCalledWith(expect.objectContaining({
      verification: undefined,
      keyword: undefined,
      limit: 20,
    }))
    expect(wrapper.vm.list.phase.value).toBe('success')
    expect(wrapper.vm.list.rows.value).toHaveLength(1)
    wrapper.unmount()
  })

  it('关键字走服务端搜索：改值不发请求，回车才带着 keyword 重打一页', async () => {
    const wrapper = await mountPage()
    const before = mockAdminApi.listAdminUsers.mock.calls.length
    wrapper.vm.keyword = '小明'
    await flushPromises()
    expect(mockAdminApi.listAdminUsers.mock.calls.length,
      '每敲一个字打一次服务端会把列表打成请求风暴').toBe(before)
    await wrapper.find('input').trigger('keyup', { key: 'Enter', code: 'Enter' })
    await flushPromises()
    expect(mockAdminApi.listAdminUsers.mock.calls.length).toBe(before + 1)
    expect(mockAdminApi.listAdminUsers).toHaveBeenLastCalledWith(expect.objectContaining({ keyword: '小明' }))
    wrapper.unmount()
  })

  it('封禁 ACTIVE 账号：请求体只有契约分量，未填的 otpCode 不出现为空串', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'DISABLE')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.vm.reason = '  发布违规内容，按校规处置  '
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.actOnUser).toHaveBeenCalledWith({
      userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      action: 'DISABLE',
      reason: '发布违规内容，按校规处置',
    })
    wrapper.unmount()
  })

  it('拉黑弹窗默认永久（0），改填分钟数后 body 真带 durationMinutes', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openSanction(wrapper.vm.list.rows.value[0], 'BLACKLIST')
    expect(wrapper.vm.sanctionDurationMinutes).toBe(0)
    wrapper.vm.sanctionDurationMinutes = 1440
    wrapper.vm.sanctionReason = '发布违规内容，按校规处置'
    await wrapper.vm.confirmSanction()
    await flushPromises()
    expect(mockAdminApi.blacklistUser).toHaveBeenCalledWith('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001', {
      durationMinutes: 1440,
      reason: '发布违规内容，按校规处置',
    })
    wrapper.unmount()
  })

  it('解封走同一条路由、动作名为 ENABLE，并带上裁剪后的 MFA 口令', async () => {
    mockAdminApi.listAdminUsers.mockResolvedValue(pageBody([row({ status: 'DISABLED' })]))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'ENABLE')
    wrapper.vm.reason = '申诉成立，恢复账号'
    wrapper.vm.otpCode = ' 432143 '
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.actOnUser).toHaveBeenCalledWith({
      userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      action: 'ENABLE',
      reason: '申诉成立，恢复账号',
      otpCode: '432143',
    })
    wrapper.unmount()
  })

  it('理由不足 2 字符：不发请求、不进入提交态、弹窗保持打开', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'DISABLE')
    wrapper.vm.reason = '短'
    await wrapper.vm.confirm()
    expect(mockAdminApi.actOnUser).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('操作理由至少 2 个字符（进审计日志）')
    expect(wrapper.vm.list.phase.value).not.toBe('submitting')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.unmount()
  })

  it('仍未装配的重置密码：拦住并给出理由，绝不发请求；已装配的三条放行进对话框', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'RESET_CREDENTIAL')
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('服务端未装配'))
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'REVOKE_SESSIONS')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.vm.dialogVisible = false
    await wrapper.vm.confirm()
    expect(mockAdminApi.actOnUser).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('已注销账号不再提供处置入口', async () => {
    mockAdminApi.listAdminUsers.mockResolvedValue(pageBody([row({ status: 'DELETED' })]))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'ENABLE')
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(mockElMessage.warning).toHaveBeenCalledWith('已注销账号不再提供处置入口')
    wrapper.unmount()
  })

  it('503 CAPABILITY_NOT_CONFIGURED：文案点名"服务端未装配"，页面回到可操作态', async () => {
    mockAdminApi.actOnUser.mockRejectedValueOnce(failure('CAPABILITY_NOT_CONFIGURED', '用例尚未装配'))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'DISABLE')
    wrapper.vm.reason = '违规内容处置'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('该操作服务端未装配'))
    expect(wrapper.vm.list.phase.value).toBe('success')
    wrapper.unmount()
  })

  it('回执缺 auditLogId（审计矩阵未接入）时如实标注，不拼 undefined', async () => {
    const wrapper = await mountPage()
    const withoutAudit = { ...receipt(), auditLogId: undefined } as unknown as Schemas['AdminActionReceipt']
    expect(wrapper.vm.receiptText(withoutAudit)).toContain('审计日志 ID 未回填')
    expect(wrapper.vm.receiptText(withoutAudit)).not.toContain('undefined')
    expect(wrapper.vm.receiptText(receipt({ auditLogId: '0197bbbb' }))).toContain('审计 0197bbbb')
    expect(wrapper.vm.receiptText(receipt())).toContain('已执行')
    expect(wrapper.vm.receiptText(receipt({ state: 'PENDING_APPROVAL' }))).toContain('待二次审批')
    wrapper.unmount()
  })

  it('加载更多：带上一页游标并追加行', async () => {
    mockAdminApi.listAdminUsers.mockReset()
    mockAdminApi.listAdminUsers
      .mockResolvedValueOnce(pageBody([row()], { nextCursor: 'cursor-1', hasMore: true }))
      .mockResolvedValueOnce(pageBody([row({ userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0009' })]))
    const wrapper = await mountPage()
    expect(wrapper.vm.list.hasMore.value).toBe(true)
    await wrapper.vm.list.loadMore()
    expect(mockAdminApi.listAdminUsers).toHaveBeenLastCalledWith({ verification: undefined, limit: 20, cursor: 'cursor-1' })
    expect(wrapper.vm.list.rows.value).toHaveLength(2)
    wrapper.unmount()
  })

  it('本人那一行不放处置入口：服务端会 403「不能对自己的账号执行封禁/解封」', async () => {
    mockAuthApi.me.mockResolvedValue({ userId: row().userId })
    const wrapper = await mountPage()
    expect(wrapper.vm.selfId).toBe(row().userId)
    expect(wrapper.vm.isSelf(row())).toBe(true)
    wrapper.vm.openAction(row(), 'DISABLE')
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('自己的账号'))
    expect(mockAdminApi.actOnUser).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('封禁/解封的 MFA 前置写在弹窗里：未绑定 MFA 时服务端直接 403', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.MFA_NOTICE).toContain('AUTH_MFA_REQUIRED')
    expect(wrapper.vm.MFA_NOTICE).toContain('30 秒')
    expect(wrapper.vm.SELF_NOTICE).toContain('封禁/解封')
    wrapper.unmount()
  })

  it('读列表失败：进入 error 态并透出服务端码，可重试', async () => {
    mockAdminApi.listAdminUsers.mockRejectedValueOnce(failure('ACCESS_DENIED', '需要管理端角色'))
    const wrapper = await mountPage()
    expect(wrapper.vm.list.phase.value).toBe('error')
    expect(wrapper.vm.list.errorText.value).toContain('ACCESS_DENIED')
    wrapper.unmount()
  })

  /*
   * 真进程 E2E（§53）实测出来的两条**相反**结论都在这里钉住：
   * ① 校级管理员执行 GRANT_MODERATOR = 403 ACCESS_DENIED（管理角色须平台管理员签发）→ 必须按住；
   * ② 同一个人执行 REVOKE_MODERATOR = 200（revokeRole 按角色精确命中，只有跨校/自剪才被挡）
   *    → **不能**按住，按住等于替运营制造一件做不了的事。
   *
   * 2026-11-13：动作收进「更多操作」后，菜单项是懒渲染的，不能再按初始 DOM 取按钮。
   * 断言改到 securityDisabled()——菜单项 disabled 绑的就是这一个函数，角色闸门判断没有被绕开；
   * 另外仍验「更多操作」入口真实渲染，避免整块被 v-if 吃掉。
   */
  function labels(wrapper: Awaited<ReturnType<typeof mountPage>>, label: string) {
    return wrapper.findAll('button').filter((node) => node.text() === label)
  }

  it('校级管理员：授予版主按住并给出原因，回收版主与撤销会话照常可点（E2E 实测的可执行边界）', async () => {
    mockAuthApi.me.mockResolvedValue({ userId: ADMIN_ID, role: 'SCHOOL_ADMIN' })
    const wrapper = await mountPage()
    expect(wrapper.vm.canIssueRoles).toBe(false)
    expect(wrapper.vm.securityDisabled('GRANT_MODERATOR')).toBe(true)
    // 校级管理员回收本校版主在 E2E 里是 200：把它一起按住就是替运营制造做不了的事
    expect(wrapper.vm.securityDisabled('REVOKE_MODERATOR')).toBe(false)
    expect(wrapper.vm.securityDisabled('REVOKE_SESSIONS')).toBe(false)
    expect(labels(wrapper, '更多操作').length, '「更多操作」未渲染').toBeGreaterThan(0)
    expect(wrapper.vm.ROLE_GATE_NOTICE).toContain('平台管理员')
    wrapper.unmount()
  })

  it('平台管理员：版主动作放开（角色闸只认 /auth/me 的 role，不认前端猜测）', async () => {
    mockAuthApi.me.mockResolvedValue({ userId: ADMIN_ID, role: 'PLATFORM_ADMIN' })
    const wrapper = await mountPage()
    expect(wrapper.vm.canIssueRoles).toBe(true)
    expect(wrapper.vm.securityDisabled('GRANT_MODERATOR')).toBe(false)
    wrapper.unmount()
  })

  it('/auth/me 取不到时角色闸退回最小心：版主动作必须按住，不得默认放开', async () => {
    mockAuthApi.me.mockRejectedValueOnce(new Error('网络不可用'))
    const wrapper = await mountPage()
    expect(wrapper.vm.canIssueRoles).toBe(false)
    expect(wrapper.vm.securityDisabled('GRANT_MODERATOR')).toBe(true)
    wrapper.unmount()
  })

  it('更多操作：未知命令不误开弹窗，撤销会话按命令分发', async () => {
    const wrapper = await mountPage()
    const target = wrapper.vm.list.rows.value[0]
    wrapper.vm.rowCommand(target, 'RESET_CREDENTIAL')
    wrapper.vm.rowCommand(target, 'NOT_A_COMMAND')
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(mockAdminApi.actOnUser).not.toHaveBeenCalled()

    wrapper.vm.rowCommand(target, 'REVOKE_SESSIONS')
    expect(wrapper.vm.activeAction).toBe('REVOKE_SESSIONS')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.unmount()
  })

  // ---------- 用户档案抽屉（V69）：内容审核台作者深链的落点 ----------

  it('无深链时档案抽屉不打开（既有列表行为不变）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.detailVisible).toBe(false)
    wrapper.unmount()
  })

  it('深链 /v2/users?userId=…：开档案抽屉，档案取当前页行，帖子按契约 authorId 直查服务端', async () => {
    mockRoute.query = { userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001' }
    mockAdminApi.listAdminContents.mockResolvedValue({
      items: [{
        contentId: '0197cccc-7bbb-7ccc-8ddd-eeeeffff0003',
        tenantId: '101',
        kind: 'POST',
        state: 'UNDER_REVIEW',
        title: '深链作者的帖子',
        submittedAt: '2026-09-18T02:30:00Z',
        pinned: false,
        collapsed: false,
        machineDecision: 'RISKY',
      }] as unknown as ContentRow[],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    expect(wrapper.vm.detailVisible).toBe(true)
    expect(wrapper.vm.detailUserId).toBe('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001')
    // 档案事实来自当前页行（昵称是行里的"小明"，不是编出来的）
    expect(wrapper.vm.detailUser?.nickname).toBe('小明')
    expect(mockAdminApi.listAdminContents).toHaveBeenCalledWith({
      authorId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      limit: 20,
    })
    expect(wrapper.vm.authorPosts).toHaveLength(1)
    wrapper.unmount()
  })

  it('深链用户不在当前页：档案由 GET /admin/users/{id} 合成（不再是死链）；帖子检索照发', async () => {
    mockRoute.query = { userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0999' }
    const wrapper = await mountPage()
    expect(wrapper.vm.detailVisible).toBe(true)
    expect(mockAdminApi.listAdminContents).toHaveBeenCalledWith({
      authorId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0999',
      limit: 20,
    })
    // 列表页没有这一行时，档案事实必须来自服务端详情端点——昵称/角色/认证三格都是它下发的。
    expect(mockAdminApi.getAdminUserDetail).toHaveBeenCalledWith(
      '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0999', { skipCache: true })
    expect(wrapper.vm.detailUser?.nickname).toBe('远端用户')
    expect(wrapper.vm.detailUser?.role).toBe('STUDENT')
    expect(wrapper.vm.detailUser?.verification).toBe('UNVERIFIED')
    expect(wrapper.vm.detailUserId).toBe('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0999')
    expect(wrapper.text()).toContain('远端用户')
    wrapper.unmount()
  })

  it('深链用户不在当前页且详情读失败：如实提示档案读取失败（含 ID），不编造档案行', async () => {
    mockRoute.query = { userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0999' }
    mockAdminApi.getAdminUserDetail.mockRejectedValue(new Error('not in scope'))
    const wrapper = await mountPage()
    expect(wrapper.vm.detailVisible).toBe(true)
    expect(wrapper.vm.detailUser).toBeNull()
    expect(wrapper.vm.detailUserId).toBe('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0999')
    expect(wrapper.text()).toContain('档案读取失败')
    expect(wrapper.text()).toContain('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0999')
    wrapper.unmount()
  })

  it('手动认证入口：只有校级/平台管理员看得到，未认证账号才渲染按钮', async () => {
    mockAuthApi.me.mockResolvedValue({ userId: ADMIN_ID, role: 'MODERATOR' })
    const wrapper = await mountPage()
    expect(wrapper.vm.canGrantVerification).toBe(false)
    wrapper.unmount()

    mockAuthApi.me.mockResolvedValue({ userId: ADMIN_ID, role: 'SCHOOL_ADMIN' })
    const admin = await mountPage()
    expect(admin.vm.canGrantVerification).toBe(true)
    admin.unmount()
  })

  it('深链 userId 形状非法：开抽屉但不发帖子查询（契约注明非法 UUIDv7 服务端 400）', async () => {
    mockRoute.query = { userId: 'not-a-uuid' }
    const wrapper = await mountPage()
    expect(wrapper.vm.detailVisible).toBe(true)
    expect(mockAdminApi.listAdminContents).not.toHaveBeenCalled()
    expect(wrapper.vm.postsError).toContain('形状不合法')
    wrapper.unmount()
  })

  it('档案内查看正文：与审核台同一 /admin/contents/{id} 详情；「去审核」跳内容审核台', async () => {
    mockRoute.query = { userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001' }
    const wrapper = await mountPage()
    await wrapper.vm.openPostBody({ contentId: '0197cccc-7bbb-7ccc-8ddd-eeeeffff0003' } as ContentRow)
    await flushPromises()
    expect(mockAdminApi.getAdminContent).toHaveBeenCalledWith('0197cccc-7bbb-7ccc-8ddd-eeeeffff0003', { skipCache: true })
    expect(wrapper.vm.postBodyVisible).toBe(true)
    expect(wrapper.vm.postBody?.body).toBe('帖子全文正文')

    wrapper.vm.goReviewQueue()
    expect(mockRouterPush).toHaveBeenCalledWith('/v2/contents')
    wrapper.unmount()
  })

  // ── 手动认证（线下窗口）：三个失败面必须拦住，成功面必须真的打到 grant 端点 ──

  it('手动认证：学号过短不发请求（契约 minLength=4）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openGrantVerify(row({ verification: 'UNVERIFIED' }))
    wrapper.vm.verifyStudentNumber = '123'
    wrapper.vm.verifyReason = '线下核验通过'
    await wrapper.vm.confirmGrantVerify()
    expect(mockAdminApi.grantAdminUserVerification).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('手动认证：理由过短发请求前就拦住（reason 要进两处审计）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openGrantVerify(row({ verification: 'UNVERIFIED' }))
    wrapper.vm.verifyStudentNumber = '20260001'
    wrapper.vm.verifyReason = 'x'
    await wrapper.vm.confirmGrantVerify()
    expect(mockAdminApi.grantAdminUserVerification).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('手动认证：成功后关弹窗、重拉列表并刷新档案（状态真会变，不能只弹 toast）', async () => {
    mockAdminApi.grantAdminUserVerification.mockResolvedValue({
      verificationId: '0197eeee-7bbb-7ccc-8ddd-eeeeffff0004',
      status: 'VERIFIED',
      studentNumberMasked: '20****01',
    })
    mockRoute.query = { userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001' }
    const wrapper = await mountPage()
    const reloadCalls = mockAdminApi.listAdminUsers.mock.calls.length
    wrapper.vm.openGrantVerify(row({ verification: 'UNVERIFIED' }))
    wrapper.vm.verifyStudentNumber = '20260001'
    wrapper.vm.verifyReason = '本人持学生证到办公室核验'
    wrapper.vm.verifyOtpCode = '123456'
    wrapper.vm.verifyExpiresAt = '2027-06-30'
    await wrapper.vm.confirmGrantVerify()
    await flushPromises()
    expect(mockAdminApi.grantAdminUserVerification).toHaveBeenCalledWith(
      '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      { studentNumber: '20260001', reason: '本人持学生证到办公室核验', otpCode: '123456', expiresAt: '2027-06-30' })
    expect(wrapper.vm.verifyVisible).toBe(false)
    expect(mockAdminApi.listAdminUsers.mock.calls.length).toBeGreaterThan(reloadCalls)
    // 档案详情必须重取：否则"认证"一栏还停在 UNVERIFIED，管理员会以为没生效。
    expect(mockAdminApi.getAdminUserDetail).toHaveBeenCalled()
    expect(mockElMessage.success).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('手动认证：409（已有生效记录/学号被占）如实提示，不吞成成功', async () => {
    mockAdminApi.grantAdminUserVerification.mockRejectedValue(new V2ApiError('该学号已被其他账号在该校绑定', 409, 'STUDENT_NUMBER_CONFLICT'))
    const wrapper = await mountPage()
    wrapper.vm.openGrantVerify(row({ verification: 'UNVERIFIED' }))
    wrapper.vm.verifyStudentNumber = '20260001'
    wrapper.vm.verifyReason = '线下核验通过'
    await wrapper.vm.confirmGrantVerify()
    expect(wrapper.vm.verifyVisible).toBe(true)
    expect(mockElMessage.warning).toHaveBeenCalled()
    expect(mockElMessage.success).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  // ── 档案内订单/跑腿详情 ──

  it('二手买家行：打开订单工作台详情，金额/五轴状态/流转都来自服务端', async () => {
    mockAdminApi.getAdminOrderDetail.mockResolvedValue({
      id: '0197ffff-7bbb-7ccc-8ddd-eeeeffff0005',
      orderNo: 'SO-2026-001',
      listingTitle: '九成新自行车',
      buyerId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      sellerId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002',
      orderState: 'COMPLETED',
      paymentState: 'PAID',
      shippingState: 'RECEIVED',
      escrowState: 'RELEASED',
      settlementState: 'SETTLED',
      priceMinor: 10000,
      paidMinor: 10000,
      refundedMinor: 0,
      currency: 'CNY',
      version: 3,
      createdAt: '2026-10-01T02:30:00Z',
      timeline: [{
        action: 'PAY', orderStateFrom: 'CREATED', orderStateTo: 'PAID',
        paymentStateFrom: 'UNPAID', paymentStateTo: 'PAID',
        settlementStateFrom: 'NONE', settlementStateTo: 'NONE',
        operatorId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001', operatorRole: 'STUDENT',
        reason: '买家付款', movedAt: '2026-10-01T02:31:00Z', toVersion: 2,
      }],
    })
    const wrapper = await mountPage()
    await wrapper.vm.openSecondhandOrderDetail({
      id: '0197ffff-7bbb-7ccc-8ddd-eeeeffff0005', role: 'BUYER', state: 'COMPLETED',
      createdAt: '2026-10-01T02:30:00Z',
    } as never)
    await flushPromises()
    expect(mockAdminApi.getAdminOrderDetail).toHaveBeenCalledWith(
      '0197ffff-7bbb-7ccc-8ddd-eeeeffff0005', { skipCache: true })
    expect(wrapper.vm.timelineDetailVisible).toBe(true)
    expect(wrapper.vm.timelineDetailError).toBe('')
    const values = wrapper.vm.timelineDetailFacts.map((f) => f.value)
    expect(values).toContain('SO-2026-001')
    expect(values).toContain('九成新自行车')
    expect(values).toContain('¥100.00')
    expect(wrapper.vm.timelineDetailMoves).toHaveLength(1)
    expect(wrapper.vm.timelineDetailMoves[0].text).toContain('PAY')
    wrapper.unmount()
  })

  it('跑腿行：打开处置详情，争议/轨迹/证据条数与赏金都列出', async () => {
    mockAdminApi.getAdminErrandOrder.mockResolvedValue({
      id: '0197ffff-7bbb-7ccc-8ddd-eeeeffff0006',
      orderNo: 'ER-2026-002',
      state: 'COMPLETED',
      blockReason: 'NONE',
      riskLevel: 'LOW',
      disputeStatus: 'NONE',
      publisherId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      riderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002',
      rewardAmountMinor: 800,
      currency: 'CNY',
      createdAt: '2026-10-02T02:30:00Z',
      version: 4,
      itemDescription: '一份热干面',
      itemType: 'CATERING',
      pickupPoint: '一食堂',
      deliverToPoint: '3 号宿舍楼',
      evidence: [{ stage: 'PICKUP' }],
      dispute: { status: 'OPEN', category: 'LATE', description: '晚到 20 分钟' },
      location: { status: 'JUMP_DETECTED', anomalyReason: '跳点距离超限' },
      phoneWindow: { status: 'OPEN' },
      receipt: { attempts: 1, locked: false },
    })
    const wrapper = await mountPage()
    await wrapper.vm.openErrandDetail({
      id: '0197ffff-7bbb-7ccc-8ddd-eeeeffff0006', role: 'PUBLISHER', state: 'COMPLETED',
      createdAt: '2026-10-02T02:30:00Z',
    } as never)
    await flushPromises()
    const values = wrapper.vm.timelineDetailFacts.map((f) => f.value)
    expect(values).toContain('ER-2026-002')
    expect(values).toContain('¥8.00')
    expect(values).toContain('1')
    expect(values.some((v) => v.includes('JUMP_DETECTED'))).toBe(true)
    expect(values.some((v) => v.includes('晚到 20 分钟'))).toBe(true)
    wrapper.unmount()
  })

  it('行 ID 形状非法：订单/跑腿详情不发请求（契约对非法 UUIDv7 直接 400）', async () => {
    const wrapper = await mountPage()
    await wrapper.vm.openSecondhandOrderDetail({ id: 'not-a-uuid', role: 'BUYER' } as never)
    await wrapper.vm.openErrandDetail({ id: 'not-a-uuid', role: 'PUBLISHER' } as never)
    expect(mockAdminApi.getAdminOrderDetail).not.toHaveBeenCalled()
    expect(mockAdminApi.getAdminErrandOrder).not.toHaveBeenCalled()
    expect(wrapper.vm.timelineDetailVisible).toBe(false)
    wrapper.unmount()
  })

  it('权限拉取失败：角色/私信闸 fail-closed，指派入口与私信 tab 不放行（服务端始终是强制方）', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    await flushPromises()
    // 拉取失败 loaded=false：has() 本身 fail-open（侧边栏口径），页面闸必须再与 loaded 相与
    expect(wrapper.vm.canAssignRoles).toBe(false)
    expect(wrapper.vm.canViewDm).toBe(false)
    wrapper.unmount()
  })

  it('权限加载成功：持有 roles.assign 时指派入口放开，未持 users.dm-view 私信 tab 仍收起', async () => {
    mockAuthApi.myPermissions.mockResolvedValue({ keys: ['roles.assign'], permissions: [], source: 'BUILTIN' })
    const wrapper = await mountPage()
    await flushPromises()
    await flushPromises()
    expect(wrapper.vm.canAssignRoles).toBe(true)
    expect(wrapper.vm.canViewDm).toBe(false)
    wrapper.unmount()
  })

  it('用户档案的私信权限只显示案件入口说明，不加载任意账号会话或正文', async () => {
    mockAuthApi.myPermissions.mockResolvedValue({ keys: ['users.dm-view'], permissions: [], source: 'BUILTIN' })
    const wrapper = await mountPage()
    await flushPromises()
    await flushPromises()

    expect(wrapper.vm.canViewDm).toBe(true)
    wrapper.vm.openDetail('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001')
    await flushPromises()
    expect(wrapper.text()).toContain('私信正文仅可从具体举报案件查看')
    expect(wrapper.text()).not.toContain('查看会话列表')
    wrapper.unmount()
  })

  it('档案详情过期响应：先发出的慢档案在目标切换后落地，不覆盖新档案', async () => {
    const wrapper = await mountPage()
    let resolveSlow: (value: Schemas['AdminUserDetailView']) => void = () => undefined
    mockAdminApi.getAdminUserDetail.mockImplementationOnce(
      () => new Promise<Schemas['AdminUserDetailView']>((resolve) => { resolveSlow = resolve }))
    mockAdminApi.getAdminUserDetail.mockResolvedValueOnce({
      userId: '0197bbbb-7bbb-7ccc-8ddd-eeeeffff0002', tenantId: '101', displayName: '档案B', banned: false,
      banReason: null, mutedUntil: null, muteReason: null, registeredAt: '2026-09-01T02:30:00Z',
      lastActiveAt: null, mutedNow: false, role: 'STUDENT', verification: 'UNVERIFIED',
    } as Schemas['AdminUserDetailView'])
    wrapper.vm.openDetail('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001')
    wrapper.vm.openDetail('0197bbbb-7bbb-7ccc-8ddd-eeeeffff0002')
    await flushPromises()
    expect(wrapper.vm.userDetail?.displayName).toBe('档案B')
    // 迟到的 A 档案响应：必须被 detailSeq 闸丢弃
    resolveSlow({
      userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001', tenantId: '101', displayName: '档案A', banned: true,
      banReason: '旧档案', mutedUntil: null, muteReason: null, registeredAt: '2026-09-01T02:30:00Z',
      lastActiveAt: null, mutedNow: false, role: 'STUDENT', verification: 'UNVERIFIED',
    } as Schemas['AdminUserDetailView'])
    await flushPromises()
    expect(wrapper.vm.userDetail?.displayName).toBe('档案B')
    expect(wrapper.vm.userDetail?.banned).toBe(false)
    wrapper.unmount()
  })

  it('帖子列表过期响应：旧档案的慢帖子不覆盖新档案的帖子', async () => {
    const wrapper = await mountPage()
    let resolveSlow: (value: { items: ContentRow[]; nextCursor: null; hasMore: boolean }) => void = () => undefined
    mockAdminApi.listAdminContents.mockImplementationOnce(
      () => new Promise<{ items: ContentRow[]; nextCursor: null; hasMore: boolean }>((resolve) => { resolveSlow = resolve }))
    mockAdminApi.listAdminContents.mockResolvedValueOnce({
      items: [{
        id: '0197cccc-7bbb-7ccc-8ddd-eeeeffff0003', kind: 'POST', moderationState: 'UNDER_REVIEW',
        title: 'B的帖子', body: '', media: [], createdAt: '2026-09-18T02:30:00Z',
      } as ContentRow],
      nextCursor: null, hasMore: false,
    })
    wrapper.vm.openDetail('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001')
    wrapper.vm.openDetail('0197bbbb-7bbb-7ccc-8ddd-eeeeffff0002')
    await flushPromises()
    expect(wrapper.vm.authorPosts).toHaveLength(1)
    // 迟到的 A 档案帖子：必须被 postsSeq 闸丢弃
    resolveSlow({
      items: [{
        id: '0197cccc-7bbb-7ccc-8ddd-eeeeffff0004', kind: 'POST', moderationState: 'UNDER_REVIEW',
        title: 'A的旧帖', body: '', media: [], createdAt: '2026-09-18T02:30:00Z',
      } as ContentRow],
      nextCursor: null, hasMore: false,
    })
    await flushPromises()
    expect(wrapper.vm.authorPosts).toHaveLength(1)
    expect((wrapper.vm.authorPosts[0] as ContentRow).title).toBe('B的帖子')
    wrapper.unmount()
  })

  it('关键字输入框带 maxlength=64（契约 adminListUsers keyword 上限）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-users__keyword').attributes('maxlength')).toBe('64')
    wrapper.unmount()
  })
})
