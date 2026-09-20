/**
 * 内容审核与处置页（V2）交互测试。
 *
 * 重点是"八个动作都有真实领域入口"这件事在客户端的落法：
 * 按状态给按钮（DELETED 不给任何动作）、reason 长度先住、notifyAuthor 不给开关（无落点）、
 * 以及送审时间未记录时不把它显示成某个时刻。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type ContentRow = Schemas['AdminContentRecord']

const mockAdminApi = {
  listAdminContents: vi.fn(),
  moderateContent: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

function row(overrides: Partial<ContentRow> = {}): ContentRow {
  return {
    contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    tenantId: '101',
    kind: 'POST',
    state: 'PENDING_REVIEW',
    title: '失物招领',
    author: { authorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1', handle: 'xiaoming', verification: 'VERIFIED' },
    submittedAt: '2026-09-18T02:30:00Z',
    ...overrides,
  }
}

function pageBody(items: ContentRow[], extra: { nextCursor?: string | null; hasMore?: boolean } = {}): Schemas['AdminContentListResponse'] {
  return { items, nextCursor: extra.nextCursor ?? null, hasMore: extra.hasMore ?? false }
}

function receipt(overrides: Partial<Schemas['AdminActionReceipt']> = {}): Schemas['AdminActionReceipt'] {
  return {
    receiptId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00aa',
    action: 'APPROVE',
    state: 'APPLIED',
    occurredAt: '2026-09-20T02:30:00Z',
    ...overrides,
  } as unknown as Schemas['AdminActionReceipt']
}

function failure(code: string, message: string): V2ApiError {
  return new V2ApiError({
    code, number: 40_900, httpStatus: 409, message, traceId: 'tr-3', retryable: false, details: {}, envelope: true,
  })
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listAdminContents.mockResolvedValue(pageBody([row()]))
  mockAdminApi.moderateContent.mockResolvedValue(receipt())
})

describe('内容审核与处置页（V2）', () => {
  it('首屏：查询参数与本地筛选口径都按服务端事实呈现', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAdminContents).toHaveBeenCalledWith({
      state: undefined, reviewOnly: undefined, limit: 20,
    })
    // 本地筛选与弹窗文案都由登记表驱动：W1 补齐服务端筛选后删条目，这两处会一起消失，
    // 不会留下"看起来在筛"的空壳（users 页同一口径，见 users/index.spec.ts）。
    expect(wrapper.vm.LOCAL_FILTER).toBe(true)
    expect(wrapper.vm.list.localNote.value).toContain('服务端不按 state/reviewOnly 过滤')
    expect(wrapper.vm.NOTIFY_NOTICE).toContain('notifyAuthor')
    wrapper.unmount()
  })

  it.each([
    ['PENDING_REVIEW', ['APPROVE', 'REJECT', 'DELETE']],
    ['PUBLISHED', ['FOLD', 'TOP', 'UNTOP', 'DELETE']],
    ['FOLDED', ['UNFOLD', 'TOP', 'DELETE']],
    ['REMOVED', ['RESTORE']],
    ['DELETED', []],
  ])('状态 %s 只给出这些动作', async (state, expected) => {
    mockAdminApi.listAdminContents.mockResolvedValue(pageBody([row({ state: state as ContentRow['state'] })]))
    const wrapper = await mountPage()
    expect([...wrapper.vm.actionsFor(wrapper.vm.list.rows.value[0])]).toEqual(expected)
    wrapper.unmount()
  })

  it('治理动作：走同一 POST 入口，notifyAuthor 恒为契约缺省 true（服务端无落点，故不给开关）', async () => {
    mockAdminApi.listAdminContents.mockResolvedValue(pageBody([row({ state: 'PUBLISHED' })]))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'FOLD')
    wrapper.vm.reason = '多图重复占位，按板块规范折叠'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.moderateContent).toHaveBeenCalledWith({
      contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      action: 'FOLD',
      reason: '多图重复占位，按板块规范折叠',
      notifyAuthor: true,
    })
    wrapper.unmount()
  })

  it('审核说明不足 2 字符：不发请求、弹窗保持打开', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'APPROVE')
    wrapper.vm.reason = ' 短 '
    await wrapper.vm.confirm()
    expect(mockAdminApi.moderateContent).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('审核说明至少 2 个字符（进审计日志）')
    expect(wrapper.vm.list.phase.value).not.toBe('submitting')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.unmount()
  })

  it('状态守卫：客户端不给出该状态之外的动作请求（服务端仍是终审）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'RESTORE')
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(mockElMessage.warning).toHaveBeenCalledWith('当前状态下不可执行该操作')
    wrapper.unmount()
  })

  it('本地筛选：状态与"只看送审队列"共同收敛已加载行', async () => {
    mockAdminApi.listAdminContents.mockResolvedValue(pageBody([
      row({ contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001', state: 'PUBLISHED', submittedAt: '2026-09-17T00:00:00Z' }),
      row({ contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', state: 'PUBLISHED', submittedAt: undefined as unknown as string }),
      row({ contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0003', state: 'FOLDED' }),
    ]))
    const wrapper = await mountPage()
    wrapper.vm.stateFilter = 'PUBLISHED'
    await flushPromises()
    expect(wrapper.vm.list.rows.value).toHaveLength(2)
    wrapper.vm.reviewOnly = true
    await flushPromises()
    // 无送审时刻且不在待审态的那一行不算"送审队列"，不能被当成已送审
    expect(wrapper.vm.list.rows.value.map((item: ContentRow) => item.contentId))
      .toEqual(['0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'])
    // 条件仍然原样发给服务端：这是"登记表是唯一开关"的另一半——服务端补上过滤后
    // 只删登记条目就够了，页面不必再改一次查询串（当前服务端收下但不参与查询）。
    await wrapper.vm.list.reload()
    expect(mockAdminApi.listAdminContents).toHaveBeenLastCalledWith({
      state: 'PUBLISHED', reviewOnly: true, limit: 20,
    })
    wrapper.unmount()
  })

  it('CONTENT_STATE_TRANSITION_DENIED：透出服务端文案并回到可操作态', async () => {
    mockAdminApi.moderateContent.mockRejectedValueOnce(failure('CONTENT_STATE_TRANSITION_DENIED', '当前状态不允许该迁移'))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'APPROVE')
    wrapper.vm.reason = '材料齐全'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('当前状态不允许该迁移'))
    expect(wrapper.vm.list.phase.value).toBe('success')
    wrapper.unmount()
  })

  it('作者快照：handle 缺失退回账号前缀，绝不留空白', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.authorText(row())).toContain('xiaoming')
    expect(wrapper.vm.authorText(row({ author: { authorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1', handle: undefined as unknown as string, verification: 'UNVERIFIED' } })))
      .toContain('昵称未下发')
    expect(wrapper.vm.authorText(row({ author: undefined as unknown as ContentRow['author'] }))).toBe('匿名/未下发')
    wrapper.unmount()
  })

  it('回执：message 与审计 ID 各自如实拼接', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.receiptText(receipt({ message: '已提交复核队列' })))
      .toBe('已受理（APPLIED）；已提交复核队列；审计日志 ID 未回填（管理端审计矩阵待接入）')
    expect(wrapper.vm.receiptText(receipt({ auditLogId: '0197eeee' }))).toContain('审计 0197eeee')
    wrapper.unmount()
  })

  it('送审时间未记录时显示「未记录」而不是空串', async () => {
    mockAdminApi.listAdminContents.mockResolvedValue(pageBody([row({ submittedAt: undefined as unknown as string })]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('未记录')
    wrapper.unmount()
  })
})
