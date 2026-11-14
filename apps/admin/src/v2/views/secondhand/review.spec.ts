import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import Review from './review.vue'


vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessageBox: { alert: vi.fn(), confirm: vi.fn(), prompt: vi.fn() } }
})

vi.mock('../../api/admin', () => ({
  listSecondhandReviewQueue: vi.fn(),
  reviewSecondhandListing: vi.fn(),
  getAdminSecondhandListingDetail: vi.fn(),
  adminDeleteListingComment: vi.fn(),
  getAdminMediaDownloadUrl: vi.fn(),
}))

const mockAdminApi = vi.mocked(await import('../../api/admin'), true)

const listingRow = {
  id: '018f0000-0000-7000-8000-00000000c1a1',
  seller: { authorId: '018f0000-0000-7000-8000-00000000c2b2', handle: '卖家甲', verification: 'VERIFIED' },
  anonymous: false,
  title: '九成新山地车',
  description: '描述',
  conditionLevel: 'GOOD',
  priceAmountMinor: 15000,
  currency: 'CNY',
  state: 'REVIEWING',
  createdAt: '2026-09-30T02:00:00Z',
}

async function mountPage() {
  const wrapper = mount(Review, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.listSecondhandReviewQueue.mockResolvedValue({
    items: [listingRow] as never, nextCursor: null, hasMore: false,
  } as never)
})

describe('二手商品审核队列（V2）', () => {
  it('首屏读待审核队列：行就位、默认 state=REVIEWING', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.stateFilter).toBe('REVIEWING')
    expect(wrapper.vm.rows).toHaveLength(1)
    expect(mockAdminApi.listSecondhandReviewQueue).toHaveBeenCalled()
  })

  it('匿名商品行：按 persona 头像 + 昵称渲染，并保留真实卖家供追溯', async () => {
    const anonRow = {
      ...listingRow,
      anonymous: true,
      seller: {
        authorId: listingRow.seller.authorId,
        handle: '卖家甲',
        verification: 'VERIFIED',
        anonymous: true,
        anonymousName: '晨雾熊猫',
        anonymousAvatar: 'panda',
      },
    }
    mockAdminApi.listSecondhandReviewQueue.mockResolvedValue({
      items: [anonRow] as never, nextCursor: null, hasMore: false,
    } as never)
    const wrapper = await mountPage()
    // el-table 在 jsdom 下的行渲染不保证在同一 tick 落定；直接验证页面共用的展示函数，
    // 模板本身只调用这两个函数，避免测试依赖表格内部渲染时序。
    const vm = wrapper.vm as unknown as {
      sellerLabel: (seller: unknown) => string
      sellerAvatar: (seller: unknown) => string | null
    }
    expect(vm.sellerLabel(anonRow.seller)).toContain('晨雾熊猫')
    expect(vm.sellerLabel(anonRow.seller)).toContain('卖家甲')
    expect(vm.sellerAvatar(anonRow.seller)).toBeTruthy()
  })

  it('加载失败进错误相位并可重试；不伪装成功', async () => {
    mockAdminApi.listSecondhandReviewQueue.mockRejectedValue(new Error('网络断开'))
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.vm.errorText).toContain('网络断开')

    mockAdminApi.listSecondhandReviewQueue.mockResolvedValue({
      items: [listingRow] as never, nextCursor: null, hasMore: false,
    } as never)
    await wrapper.vm.reload()
    expect(wrapper.vm.phase).toBe('ready')
  })

  it('审核决策：理由过短被拦、通过后刷新队列', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()

    vi.mocked(ElMessageBox.prompt).mockRejectedValue('cancel')
    await wrapper.vm.openDecision(listingRow, 'APPROVE')
    expect(mockAdminApi.reviewSecondhandListing).not.toHaveBeenCalled()

    vi.mocked(ElMessageBox.prompt).mockResolvedValue({ value: '图片与实物不符' } as never)
    mockAdminApi.reviewSecondhandListing.mockResolvedValue({ ...listingRow, state: 'REJECTED' } as never)
    await wrapper.vm.openDecision(listingRow, 'REJECT')
    expect(mockAdminApi.reviewSecondhandListing).toHaveBeenCalledWith(
      listingRow.id, { decision: 'REJECT', reason: '图片与实物不符' },
    )
    expect(mockAdminApi.listSecondhandReviewQueue).toHaveBeenCalledTimes(2)
  })

  it('详情抽屉：按 id 拉取全字段 + 留言首屏；失败置空不拿列表行冒充', async () => {
    const comment = {
      id: '018f0000-0000-7000-8000-00000000c3c3',
      authorId: '018f0000-0000-7000-8000-00000000c4d4',
      body: '还在吗',
      anonymous: true,
      state: 'PUBLISHED',
      createdAt: '2026-09-30T03:00:00Z',
    }
    mockAdminApi.getAdminSecondhandListingDetail.mockResolvedValue({
      listing: { ...listingRow, mediaIds: [], description: '全字段描述', contactPolicy: 'DM_ONLY' },
      comments: [comment], commentsNextCursor: 'comment-2', commentsHasMore: true,
    } as never)
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(wrapper.vm.rows[0])
    expect(mockAdminApi.getAdminSecondhandListingDetail).toHaveBeenCalledWith(listingRow.id, { limit: 20 })
    expect(wrapper.vm.detailVisible).toBe(true)
    // 详情必须直读契约行：商品全字段 + 已发布留言都在同一响应里
    expect(wrapper.vm.detail?.comments).toHaveLength(1)
    expect(wrapper.vm.detail?.commentsNextCursor).toBe('comment-2')

    await wrapper.vm.loadMoreComments()
    expect(mockAdminApi.getAdminSecondhandListingDetail).toHaveBeenLastCalledWith(
      listingRow.id, { limit: 20, cursor: 'comment-2' },
    )

    mockAdminApi.getAdminSecondhandListingDetail.mockRejectedValue(new Error('商品不存在或不属于当前学校'))
    await wrapper.vm.openDetail(wrapper.vm.rows[0])
    expect(wrapper.vm.detail).toBeNull()
    expect(wrapper.vm.detailError).toContain('商品不存在')
  })

  it('删除留言：理由必填并进请求；成功后重读详情让列表收敛', async () => {
    const { ElMessageBox } = await import('element-plus')
    const comment = {
      id: '018f0000-0000-7000-8000-00000000c3c3',
      authorId: '018f0000-0000-7000-8000-00000000c4d4',
      body: '违规内容',
      anonymous: false,
      state: 'PUBLISHED',
      createdAt: '2026-09-30T03:00:00Z',
    }
    mockAdminApi.getAdminSecondhandListingDetail.mockResolvedValue({
      listing: { ...listingRow, mediaIds: [] }, comments: [comment], commentsNextCursor: null, commentsHasMore: false,
    } as never)
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(wrapper.vm.rows[0])

    vi.mocked(ElMessageBox.prompt).mockRejectedValueOnce('cancel')
    await wrapper.vm.openDeleteComment(comment)
    expect(mockAdminApi.adminDeleteListingComment).not.toHaveBeenCalled()

    vi.mocked(ElMessageBox.prompt).mockResolvedValueOnce({ value: '包含广告引流' } as never)
    mockAdminApi.adminDeleteListingComment.mockResolvedValue(undefined as never)
    await wrapper.vm.openDeleteComment(comment)
    expect(mockAdminApi.adminDeleteListingComment).toHaveBeenCalledWith(comment.id, '包含广告引流')
    // 删完必须重读：本页只显示 PUBLISHED，服务端软删后该行不该继续挂在详情里
    expect(mockAdminApi.getAdminSecondhandListingDetail).toHaveBeenCalledTimes(2)
  })
})
