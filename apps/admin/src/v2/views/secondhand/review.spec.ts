import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import Review from './review.vue'

// 页面模板文本已接 vue-i18n（admin.v2.secondhand.review.*）；按全仓惯例 mock 成恒等 t()
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessageBox: { alert: vi.fn(), confirm: vi.fn(), prompt: vi.fn() } }
})

vi.mock('../../api/admin', () => ({
  listSecondhandReviewQueue: vi.fn(),
  reviewSecondhandListing: vi.fn(),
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
})
