/**
 * 用户管理页（V2）交互测试。
 *
 * 钉住的是这个页面最容易自欺的三处：
 *  1) 服务端未装配的四个账号动作必须**拦住**（不开弹窗、不发请求），而不是发出去收 5xx；
 *  2) 列表筛选是本地筛选，页面必须把口径显示出来（否则管理员会把"未过滤"读成"已过滤"）；
 *  3) 回执文案两种形状都要如实：服务端现在会带 auditLogId（显示"审计 <id>"），
 *     缺字段的老回执则显示"未回填"——两种都不许拼出 undefined。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type UserRow = Schemas['AdminUserRecord']

const mockAdminApi = {
  listAdminUsers: vi.fn(),
  actOnUser: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

/** 页面拉 /auth/me 只为认出"本人那一行"（服务端拒绝对自己封禁/解封）；不 mock 就是在测试里真发一次请求。 */
const mockAuthApi = { me: vi.fn() }
vi.mock('../../api/auth', () => mockAuthApi)
const ADMIN_ID = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00ff'

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

function row(overrides: Partial<UserRow> = {}): UserRow {
  return {
    userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    tenantId: '101',
    nickname: '小明',
    phone: '138****1111',
    role: 'STUDENT',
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
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  // resetAllMocks 而不是 clearAllMocks：一次性的 mockResolvedValueOnce 队列会跨用例泄漏，
  // 上一个用例没消费完的队列会把下一个用例的失败注入变成成功。
  vi.resetAllMocks()
  mockAdminApi.listAdminUsers.mockResolvedValue(pageBody([row()]))
  mockAdminApi.actOnUser.mockResolvedValue(receipt())
  // 缺省让"当前登录者"是另一个账号，免得既有用例被 self 闸门按住
  mockAuthApi.me.mockResolvedValue({ userId: ADMIN_ID })
})

describe('用户管理页（V2）', () => {
  it('首屏：只带契约声明的查询参数，limit 走客户端缺省', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAdminUsers).toHaveBeenCalledWith({ keyword: undefined, verification: undefined, limit: 20 })
    expect(wrapper.vm.list.phase.value).toBe('success')
    expect(wrapper.vm.list.rows.value).toHaveLength(1)
    wrapper.unmount()
  })

  it('本地筛选生效且必须把口径显示出来（服务端不参与过滤）', async () => {
    mockAdminApi.listAdminUsers.mockResolvedValue(pageBody([
      row({ nickname: '小明' }),
      row({ userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', nickname: '小红' }),
    ]))
    const wrapper = await mountPage()
    expect(wrapper.vm.list.localNote.value).toContain('本地筛选')
    expect(wrapper.vm.list.localNote.value).toContain('已加载 2 行，命中 2 行')
    wrapper.vm.keyword = '小明'
    await flushPromises()
    expect(wrapper.vm.list.rows.value.map((item: UserRow) => item.nickname)).toEqual(['小明'])
    expect(wrapper.vm.list.localNote.value).toContain('命中 1 行')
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
    expect(mockAdminApi.listAdminUsers).toHaveBeenLastCalledWith({ keyword: undefined, verification: undefined, limit: 20, cursor: 'cursor-1' })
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
})
