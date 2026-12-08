import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const mockAdminApi = vi.hoisted(() => ({
  listAdminContentComments: vi.fn(),
  listUserTimeline: vi.fn(),
  adminDeleteComment: vi.fn(),
  getCommentReactionAdjustment: vi.fn(),
  setCommentReactionAdjustment: vi.fn(),
  pinComment: vi.fn(),
  unpinComment: vi.fn(),
}))
vi.mock('../../api/admin', () => mockAdminApi)

const mockRouterPush = vi.fn()
vi.mock('vue-router', () => ({ useRouter: () => ({ push: mockRouterPush }) }))

const mockMessages = { success: vi.fn(), error: vi.fn(), warning: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockMessages }))

const CONTENT = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
const COMMENT = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002'

function row(overrides: Record<string, unknown> = {}) {
  return {
    commentId: COMMENT,
    contentId: CONTENT,
    parentId: null,
    rootId: COMMENT,
    body: '答疑评论',
    authorId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0003',
    anonymous: false,
    status: 'VISIBLE',
    replyCount: 0,
    createdAt: '2026-11-30T06:00:00Z',
    actualReactionCount: 5,
    adjustment: 2,
    reactionCount: 7,
    authorPinned: true,
    adminPinned: false,
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.listAdminContentComments.mockResolvedValue({ items: [row()], nextCursor: null, hasMore: false })
  mockAdminApi.listUserTimeline.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  mockAdminApi.getCommentReactionAdjustment.mockResolvedValue({
    targetId: COMMENT, actualReactionCount: 5, adjustment: 2, reactionCount: 7, revision: 4,
  })
  mockAdminApi.setCommentReactionAdjustment.mockResolvedValue({
    targetId: COMMENT, actualReactionCount: 5, adjustment: 3, reactionCount: 8, revision: 5, auditLogId: 'audit-adjust',
  })
  mockAdminApi.pinComment.mockResolvedValue({ commentId: COMMENT, contentId: CONTENT, pinned: true, auditLogId: 'audit-pin' })
  mockAdminApi.unpinComment.mockResolvedValue({ commentId: COMMENT, contentId: CONTENT, pinned: false, auditLogId: 'audit-unpin' })
})

describe('V2 评论治理互动操作', () => {
  it('显示真实数与展示数，按最新 revision 保存修正并回写行数据', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      keyword: string
      search: () => void
      rows: Array<ReturnType<typeof row>>
      openAdjustment: (item: ReturnType<typeof row>) => Promise<void>
      adjustmentForm: { adjustment: number; revision: number }
      adjustmentReason: string
      saveAdjustment: () => Promise<void>
    }
    vm.keyword = CONTENT
    vm.search()
    await flushPromises()
    expect(vm.rows[0].actualReactionCount).toBe(5)
    expect(vm.rows[0].reactionCount).toBe(7)
    await vm.openAdjustment(vm.rows[0])
    expect(mockAdminApi.getCommentReactionAdjustment).toHaveBeenCalledWith(COMMENT)
    vm.adjustmentForm.adjustment = 3
    vm.adjustmentReason = '根据活动抽奖校验历史数据'
    await vm.saveAdjustment()
    expect(mockAdminApi.setCommentReactionAdjustment).toHaveBeenCalledWith(COMMENT, {
      adjustment: 3, expectedRevision: 4, reason: '根据活动抽奖校验历史数据',
    })
    expect(vm.rows[0].reactionCount).toBe(8)
    expect(mockMessages.success).toHaveBeenCalledWith(expect.stringContaining('audit-adjust'))
    wrapper.unmount()
  })

  it('管理置顶需要理由且只更新管理员槽状态', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      keyword: string
      search: () => void
      rows: Array<ReturnType<typeof row>>
      openPinDialog: (item: ReturnType<typeof row>, pin: boolean) => void
      pinReason: string
      savePin: () => Promise<void>
    }
    vm.keyword = CONTENT
    vm.search()
    await flushPromises()
    vm.openPinDialog(vm.rows[0], true)
    await vm.savePin()
    expect(mockAdminApi.pinComment).not.toHaveBeenCalled()
    vm.pinReason = '经版主核实为官方答疑'
    await vm.savePin()
    expect(mockAdminApi.pinComment).toHaveBeenCalledWith(COMMENT, {
      contentId: CONTENT, reason: '经版主核实为官方答疑',
    })
    expect(vm.rows[0].authorPinned).toBe(true)
    expect(vm.rows[0].adminPinned).toBe(true)
    wrapper.unmount()
  })

  it('隐藏评论不开放置顶或计数修正入口', async () => {
    mockAdminApi.listAdminContentComments.mockResolvedValue({
      items: [row({ status: 'HIDDEN_BY_REPORT' })], nextCursor: null, hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { keyword: string; search: () => void }
    vm.keyword = CONTENT
    vm.search()
    await flushPromises()
    expect(wrapper.text()).not.toContain('调整展示数')
    expect(wrapper.text()).not.toContain('管理置顶')
    wrapper.unmount()
  })
})
