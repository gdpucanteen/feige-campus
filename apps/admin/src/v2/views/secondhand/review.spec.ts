import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import Review from './review.vue'


vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return {
    ...mod,
    ElMessage: { ...mod.ElMessage, success: vi.fn(), warning: vi.fn(), error: vi.fn(), info: vi.fn() },
    ElMessageBox: { alert: vi.fn(), confirm: vi.fn(), prompt: vi.fn() },
  }
})

vi.mock('../../api/admin', () => ({
  listSecondhandReviewQueue: vi.fn(),
  reviewSecondhandListing: vi.fn(),
  getAdminSecondhandListingDetail: vi.fn(),
  adminDeleteListingComment: vi.fn(),
  getAdminMediaDownloadUrlsBatch: vi.fn(),
  takedownSecondhandListing: vi.fn(),
  reorderSecondhandListings: vi.fn(),
  listSecondhandAppeals: vi.fn(),
  getSecondhandAppeal: vi.fn(),
  decideSecondhandAppeal: vi.fn(),
}))

// media.review 权限前置门用例要控制有效权限集：mock shared/permissions 的数据源（api/auth）
const mockAuthApi = vi.hoisted(() => ({ myPermissions: vi.fn() }))
vi.mock('../../api/auth', () => mockAuthApi)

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

beforeEach(async () => {
  vi.clearAllMocks()
  // permissions 单例跨用例残留：先清回"未加载"（fail-open），权限钉子用例里再显式注入
  const { resetPermissions } = await import('../../shared/permissions')
  resetPermissions()
  mockAdminApi.listSecondhandReviewQueue.mockResolvedValue({
    items: [listingRow] as never, nextCursor: null, hasMore: false,
  } as never)
  mockAdminApi.listSecondhandAppeals.mockResolvedValue({ items: [], nextCursor: null, hasMore: false } as never)
})

describe('二手商品审核队列（V2）', () => {
  it('申诉队列详情显示原审核理由和证据，理由达到最短长度后可翻案并显示 REVIEWING', async () => {
    const appeal = {
      id: 'appeal-1', listingId: listingRow.id, sourceReviewId: 'review-1',
      submissionText: '商品图片能够证明描述一致，请重新核查。', submittedAt: '2026-12-07T00:00:00Z', mediaIds: [],
    }
    mockAdminApi.listSecondhandAppeals.mockResolvedValueOnce({ items: [appeal], nextCursor: null, hasMore: false } as never)
    mockAdminApi.getSecondhandAppeal.mockResolvedValueOnce({ appeal, evidence: [] } as never)
    mockAdminApi.getAdminSecondhandListingDetail.mockResolvedValueOnce({
      listing: { ...listingRow, version: 7, moderationReason: '原审核认为照片模糊' },
      comments: [], commentsHasMore: false,
    } as never)
    mockAdminApi.decideSecondhandAppeal.mockResolvedValueOnce({
      appealId: appeal.id, outcome: 'OVERTURNED', listingState: 'REVIEWING', auditLogId: 'audit-1',
      occurredAt: '2026-12-07T00:01:00Z', replayed: false,
    } as never)
    const wrapper = await mountPage()
    await wrapper.get('[data-test="appeals-toggle"]').trigger('click')
    await flushPromises()
    expect((wrapper.vm as unknown as { viewMode: string }).viewMode).toBe('appeals')
    await wrapper.get('[data-test="open-appeal-detail"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('原审核认为照片模糊')
    expect(wrapper.text()).toContain(appeal.submissionText)
    expect(wrapper.get('[data-test="appeal-overturn"]').attributes('disabled')).toBeDefined()
    ;(wrapper.vm as unknown as { appealDecisionReason: string }).appealDecisionReason = '补充事实成立，送回审核队列。'
    await (wrapper.vm as unknown as { decideAppeal: (outcome: string) => Promise<void> }).decideAppeal('OVERTURNED')
    await flushPromises()

    expect(mockAdminApi.decideSecondhandAppeal).toHaveBeenCalledWith(appeal.id, {
      outcome: 'OVERTURNED', reason: '补充事实成立，送回审核队列。', expectedListingVersion: 7,
    })
    expect(wrapper.get('[data-test="appeal-resulting-listing-state"]').text()).toContain('待审核')
    wrapper.unmount()
  })

  it('低价和全套短语只显示人工核查理由，不改变商品状态', async () => {
    mockAdminApi.getAdminSecondhandListingDetail.mockResolvedValueOnce({
      listing: listingRow, comments: [], commentsHasMore: false,
      lowPriceReview: { priceAmountMinor: 500, thresholdMinor: 1000, currency: 'CNY', lowPriceMatched: true,
        matchedPhrases: ['全套'] },
    } as never)
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(listingRow)
    const hint = wrapper.get('[data-test="detail-low-price-review"]')
    expect(hint.text()).toContain('人工核查')
    expect(hint.text()).toContain('全套')
    expect(wrapper.vm.detail?.listing.state).toBe('REVIEWING')
    expect(wrapper.find('[data-test="detail-low-price-review"] button').exists()).toBe(false)
    wrapper.unmount()
  })

  it('首屏读待审核队列：行就位、默认 state=REVIEWING', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.stateFilter).toBe('REVIEWING')
    expect(wrapper.vm.rows).toHaveLength(1)
    expect(mockAdminApi.listSecondhandReviewQueue).toHaveBeenCalled()
  })

  it('线下售出与普通已售出使用不同状态文案', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      listingStatusLabel: (listing: { state: string; soldOfflineAt?: string }) => string
    }
    expect(vm.listingStatusLabel({ state: 'SOLD' })).toBe('已售出')
    expect(vm.listingStatusLabel({ state: 'SOLD', soldOfflineAt: '2026-12-04T06:00:00Z' })).toBe('已线下售出')
    wrapper.unmount()
  })

  it('在商品详情解释同图组样本边界并允许复核相关商品', async () => {
    const match = { listingId: '018f0000-0000-7000-8000-00000000c1a2', title: '需要核对版次的教材',
      createdAt: '2026-09-30T02:00:00Z' }
    mockAdminApi.getAdminSecondhandListingDetail.mockResolvedValueOnce({ listing: listingRow, comments: [],
      commentsHasMore: false, duplicatePhotoReview: { windowHours: 24, sampleLimit: 100, examinedCount: 100,
        subjectComparable: true, truncated: true, matchedCount: 1, unverifiedCount: 1, matches: [match] },
    } as never).mockResolvedValueOnce({ listing: { ...listingRow, id: match.listingId, title: match.title },
      comments: [], commentsHasMore: false,
    } as never)
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(listingRow)
    const signal = wrapper.get('[data-test="detail-duplicate-photo-review"]')
    expect(signal.text()).toContain('同图组复核')
    expect(signal.text()).toContain('1 件样本商品')
    expect(signal.text()).toContain(match.title)
    await wrapper.vm.openDetail(match.listingId)
    expect(mockAdminApi.getAdminSecondhandListingDetail).toHaveBeenLastCalledWith(match.listingId, { limit: 20 })
    wrapper.unmount()
  })

  it('已到期商品可以从详情执行违规下架并就地回显处置结果', async () => {
    const { ElMessageBox } = await import('element-plus')
    const expired = { ...listingRow, state: 'REMOVED', saleExpiredAt: '2026-12-04T06:00:00Z', version: 7 }
    const moderated = { ...expired, takedownAt: '2026-12-04T06:05:00Z', version: 8 }
    mockAdminApi.getAdminSecondhandListingDetail.mockResolvedValue({
      listing: expired, comments: [], commentsHasMore: false,
    } as never)
    mockAdminApi.takedownSecondhandListing.mockResolvedValue(moderated as never)
    vi.mocked(ElMessageBox.prompt).mockResolvedValueOnce({ value: '复核为禁售商品' } as never)
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(expired)
    await flushPromises()

    await wrapper.get('[data-test="detail-takedown"]').trigger('click')
    await flushPromises()

    expect(mockAdminApi.takedownSecondhandListing).toHaveBeenCalledExactlyOnceWith(expired.id,
      { reason: '复核为禁售商品', expectedVersion: 7 })
    expect(wrapper.vm.listingStatusLabel(wrapper.vm.detail?.listing)).toBe('已违规下架')
    expect(wrapper.find('[data-test="detail-takedown"]').exists()).toBe(false)
    wrapper.unmount()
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
      disclosure: { categoryCode: 'BOOKS', templateVersion: 2, fields: [
        { code: 'PAGES', label: '页码完整度', value: '缺第 31 页', displayValue: '缺第 31 页', photoPositions: [1] },
      ] },
      comments: [comment], commentsNextCursor: 'comment-2', commentsHasMore: true,
    } as never)
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(wrapper.vm.rows[0])
    expect(mockAdminApi.getAdminSecondhandListingDetail).toHaveBeenCalledWith(listingRow.id, { limit: 20 })
    expect(wrapper.vm.detailVisible).toBe(true)
    // 详情必须直读契约行：商品全字段 + 已发布留言都在同一响应里
    expect(wrapper.vm.detail?.comments).toHaveLength(1)
    expect(wrapper.vm.detail?.commentsNextCursor).toBe('comment-2')
    expect(wrapper.get('[data-test="detail-disclosure"]').text()).toContain('页码完整度')
    expect(wrapper.get('[data-test="detail-disclosure"]').text()).toContain('缺第 31 页')
    expect(wrapper.get('[data-test="detail-disclosure"]').text()).toContain('第 2 张图')

    await wrapper.vm.loadMoreComments()
    expect(mockAdminApi.getAdminSecondhandListingDetail).toHaveBeenLastCalledWith(
      listingRow.id, { limit: 20, cursor: 'comment-2' },
    )

    mockAdminApi.getAdminSecondhandListingDetail.mockRejectedValue(new Error('商品不存在或不属于当前学校'))
    await wrapper.vm.openDetail(wrapper.vm.rows[0])
    expect(wrapper.vm.detail).toBeNull()
    expect(wrapper.vm.detailError).toContain('商品不存在')
  })

  it('旧商品的图片签名晚到时保留当前商品的图片', async () => {
    const first = { ...listingRow, mediaIds: ['old-media'] }
    const second = { ...listingRow, id: 'another-listing', mediaIds: ['new-media'] }
    mockAdminApi.getAdminSecondhandListingDetail
      .mockResolvedValueOnce({ listing: first, comments: [], commentsHasMore: false } as never)
      .mockResolvedValueOnce({ listing: second, comments: [], commentsHasMore: false } as never)
    let finishOld!: (response: Awaited<ReturnType<typeof mockAdminApi.getAdminMediaDownloadUrlsBatch>>) => void
    mockAdminApi.getAdminMediaDownloadUrlsBatch
      .mockImplementationOnce(() => new Promise((resolve) => { finishOld = resolve }))
      .mockResolvedValueOnce({ urls: { 'new-media': { url: 'https://signed/new', expiresAt: '2026-12-05T10:00:00Z' } }, rejected: [] })
    const wrapper = await mountPage()
    try {
      const openingFirst = wrapper.vm.openDetail(first as never)
      await flushPromises()
      await wrapper.vm.openDetail(second as never)
      finishOld({ urls: { 'old-media': { url: 'https://signed/old', expiresAt: '2026-12-05T10:00:00Z' } }, rejected: [] })
      await openingFirst
      expect(wrapper.vm.detail?.listing.id).toBe(second.id)
      expect(wrapper.vm.detailMediaUrls).toEqual(['https://signed/new'])
    } finally {
      wrapper.unmount()
    }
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

  it('理由校验走 inputValidator：先 trim 再验 4~200、接受多行，不再用 inputPattern（2026-11-19 回归）', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()

    // 审核决策（APPROVE/REJECT）与违规下架两个 prompt 都要挂上同一口徑的校验器
    for (const invoke of [
      () => wrapper.vm.openDecision(wrapper.vm.rows[0], 'APPROVE'),
      () => wrapper.vm.openTakedown({ ...wrapper.vm.rows[0], state: 'ON_SALE' }),
    ] as const) {
      vi.mocked(ElMessageBox.prompt).mockResolvedValueOnce({ value: '证据充分，予以通过' } as never)
      mockAdminApi.reviewSecondhandListing.mockResolvedValue(listingRow as never)
      mockAdminApi.takedownSecondhandListing.mockResolvedValue(listingRow as never)
      await invoke()
      await flushPromises()
      const options = vi.mocked(ElMessageBox.prompt).mock.calls.at(-1)?.[2] as {
        inputValidator: (input: string) => boolean | string
        inputPattern?: RegExp
      }
      expect(options.inputValidator).toBeTypeOf('function')
      expect('inputPattern' in options).toBe(false)
      // 多行 + 首尾空白：. 不匹配换行、pattern 先于 trim 校验的旧问题都不得复现
      expect(options.inputValidator('  多行\n合法理由，证据充分  ')).toBe(true)
      expect(options.inputValidator('  abc  ')).not.toBe(true)
      expect(options.inputValidator('x'.repeat(201))).not.toBe(true)
      expect(options.inputValidator('x'.repeat(200))).toBe(true)
    }
    wrapper.unmount()
  })

  it('违规下架：理由 4~200 进请求、成功后 alert + 刷新队列；取消不发起', async () => {
    const { ElMessageBox } = await import('element-plus')
    mockAdminApi.takedownSecondhandListing.mockResolvedValue(listingRow as never)
    const wrapper = await mountPage()

    // prompt 取消（catch 分支）：不发起请求
    vi.mocked(ElMessageBox.prompt).mockRejectedValueOnce('cancel')
    const onSale = { ...wrapper.vm.rows[0], state: 'ON_SALE' }
    await wrapper.vm.openTakedown(onSale)
    expect(mockAdminApi.takedownSecondhandListing).not.toHaveBeenCalled()

    // 正常路径：理由 trim 后进请求，alert + reload
    vi.mocked(ElMessageBox.prompt).mockResolvedValueOnce({ value: '  违规销售成品食品  ' } as never)
    await wrapper.vm.openTakedown(onSale)
    await flushPromises()
    expect(mockAdminApi.takedownSecondhandListing).toHaveBeenCalledWith(listingRow.id, { reason: '违规销售成品食品' })
    expect(ElMessageBox.alert).toHaveBeenCalled()
    // 首屏 + 下架成功后的队列刷新
    expect(mockAdminApi.listSecondhandReviewQueue).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('人工排序：入口只在「在售」切片出现（单行禁用）；副本动序不污染列表；取消理由不发请求', async () => {
    const { ElMessageBox } = await import('element-plus')
    const onSaleRow = { ...listingRow, id: '018f0000-0000-7000-8000-00000000c3c3', state: 'ON_SALE' }
    const onSaleRowB = { ...listingRow, id: '018f0000-0000-7000-8000-00000000c4d4', state: 'ON_SALE' }
    mockAdminApi.listSecondhandReviewQueue.mockResolvedValue({
      items: [onSaleRow, onSaleRowB] as never, nextCursor: null, hasMore: false,
    } as never)
    const wrapper = await mountPage()
    wrapper.vm.stateFilter = 'ON_SALE'
    await wrapper.vm.reload()
    await flushPromises()

    // 入口只在 ON_SALE 切片出现；行数 <2 没有可比较的先后，按钮禁用
    expect(wrapper.find('[data-test="order-listings-btn"]').exists()).toBe(true)
    wrapper.vm.rows = [onSaleRow]
    await flushPromises()
    expect(wrapper.find('[data-test="order-listings-btn"]').attributes('disabled')).toBeDefined()

    // 副本动序：moveOrderRow 只动副本，列表 rows 不被污染；取消理由输入则不发请求
    wrapper.vm.rows = [onSaleRow, onSaleRowB]
    await flushPromises()
    await wrapper.vm.openOrderDialog()
    wrapper.vm.moveOrderRow(onSaleRowB.id, -1)
    expect(wrapper.vm.orderRows.map((r: { id: string }) => r.id))
      .toEqual([onSaleRowB.id, onSaleRow.id])
    expect(wrapper.vm.rows.map((r: { id: string }) => r.id))
      .toEqual([onSaleRow.id, onSaleRowB.id])
    vi.mocked(ElMessageBox.prompt).mockRejectedValueOnce('cancel')
    await wrapper.vm.submitListingOrder()
    expect(mockAdminApi.reorderSecondhandListings).not.toHaveBeenCalled()
    // 取消后对话框与已排好的次序都保持（用户不丢工作）
    expect(wrapper.vm.orderVisible).toBe(true)
    expect(wrapper.vm.orderRows.map((r: { id: string }) => r.id))
      .toEqual([onSaleRowB.id, onSaleRow.id])
    wrapper.unmount()
  })

  it('人工排序：提交整批最终次序 + reason；applied==requested 成功提示，applied<requested 如实警示差额', async () => {
    const { ElMessageBox } = await import('element-plus')
    const rowA = { ...listingRow, id: '018f0000-0000-7000-8000-00000000c5e5', state: 'ON_SALE' }
    const rowB = { ...listingRow, id: '018f0000-0000-7000-8000-00000000c6f6', state: 'ON_SALE' }
    mockAdminApi.listSecondhandReviewQueue.mockResolvedValue({
      items: [rowA, rowB] as never, nextCursor: null, hasMore: false,
    } as never)
    const wrapper = await mountPage()
    wrapper.vm.stateFilter = 'ON_SALE'
    await wrapper.vm.reload()
    await flushPromises()
    await wrapper.vm.openOrderDialog()
    wrapper.vm.moveOrderRow(rowA.id, 1) // A 挪到 B 后：整批次序 = [B, A]

    // 全部落位：成功提示 + 队列刷新
    vi.mocked(ElMessageBox.prompt).mockResolvedValueOnce({ value: '  运营活动需要把 B 置顶  ' } as never)
    mockAdminApi.reorderSecondhandListings.mockResolvedValueOnce(
      { requested: 2, applied: 2, firstListingId: rowB.id } as never)
    await wrapper.vm.submitListingOrder()
    await flushPromises()
    expect(mockAdminApi.reorderSecondhandListings).toHaveBeenCalledWith({
      orderedIds: [rowB.id, rowA.id], reason: '运营活动需要把 B 置顶',
    })
    const { ElMessage } = await import('element-plus')
    expect(vi.mocked(ElMessage.success)).toHaveBeenCalled()
    expect(wrapper.vm.orderVisible).toBe(false)
    // 首屏 + 手动切 ON_SALE 重读 + 排序前全量加载 + 成功后的队列刷新
    expect(mockAdminApi.listSecondhandReviewQueue).toHaveBeenCalledTimes(4)

    // 差额如实警示：applied < requested
    await wrapper.vm.openOrderDialog()
    vi.mocked(ElMessageBox.prompt).mockResolvedValueOnce({ value: '再次编排' } as never)
    mockAdminApi.reorderSecondhandListings.mockResolvedValueOnce(
      { requested: 2, applied: 1, firstListingId: rowA.id } as never)
    await wrapper.vm.submitListingOrder()
    await flushPromises()
    const { ElMessage: msg } = await import('element-plus')
    expect(vi.mocked(msg.warning)).toHaveBeenCalled()
    // 差额分支同样刷新队列：首屏 + 切片重读 + 两次排序前全量加载 + 两次编排后的重读
    expect(mockAdminApi.listSecondhandReviewQueue).toHaveBeenCalledTimes(6)
    wrapper.unmount()
  })

  it('人工排序：hasMore 时沿游标加载全部在售，提交跨页完整次序而非首屏 20 条', async () => {
    const rowA = { ...listingRow, id: '018f0000-0000-7000-8000-00000000c5e5', state: 'ON_SALE' }
    const rowB = { ...listingRow, id: '018f0000-0000-7000-8000-00000000c6f6', state: 'ON_SALE' }
    const rowC = { ...listingRow, id: '018f0000-0000-7000-8000-00000000c7f7', state: 'ON_SALE' }
    mockAdminApi.listSecondhandReviewQueue.mockResolvedValue({
      items: [rowA, rowB] as never, nextCursor: 'screen-cursor', hasMore: true,
    } as never)
    const wrapper = await mountPage()
    wrapper.vm.stateFilter = 'ON_SALE'
    await wrapper.vm.reload()
    mockAdminApi.listSecondhandReviewQueue
      .mockResolvedValueOnce({ items: [rowA] as never, nextCursor: 'all-page-2', hasMore: true } as never)
      .mockResolvedValueOnce({ items: [rowB, rowC] as never, nextCursor: null, hasMore: false } as never)

    await wrapper.vm.openOrderDialog()
    expect(mockAdminApi.listSecondhandReviewQueue).toHaveBeenNthCalledWith(3, { limit: 20, state: 'ON_SALE' })
    expect(mockAdminApi.listSecondhandReviewQueue).toHaveBeenNthCalledWith(4, { limit: 20, state: 'ON_SALE', cursor: 'all-page-2' })
    expect(wrapper.vm.orderRows.map((r: { id: string }) => r.id)).toEqual([rowA.id, rowB.id, rowC.id])
    wrapper.vm.moveOrderRow(rowC.id, -1)
    const { ElMessageBox } = await import('element-plus')
    vi.mocked(ElMessageBox.prompt).mockResolvedValueOnce({ value: '跨页活动排序' } as never)
    mockAdminApi.reorderSecondhandListings.mockResolvedValueOnce({ requested: 3, applied: 3, firstListingId: rowA.id } as never)
    await wrapper.vm.submitListingOrder()
    expect(mockAdminApi.reorderSecondhandListings).toHaveBeenCalledWith({
      orderedIds: [rowA.id, rowC.id, rowB.id], reason: '跨页活动排序',
    })
    wrapper.unmount()
  })

  it('人工排序：全量加载失败或超过契约 200 条时禁止提交，不把子集冒充整批', async () => {
    const wrapper = await mountPage()
    wrapper.vm.stateFilter = 'ON_SALE'
    await wrapper.vm.reload()
    mockAdminApi.listSecondhandReviewQueue.mockRejectedValueOnce(new Error('全量读取超时'))
    await wrapper.vm.openOrderDialog()
    expect(wrapper.vm.orderLoading).toBe(false)
    expect(wrapper.vm.orderError).toContain('全量读取超时')
    await wrapper.vm.submitListingOrder()
    expect(mockAdminApi.reorderSecondhandListings).not.toHaveBeenCalled()

    const tooMany = Array.from({ length: 200 }, (_, index) => ({
      ...listingRow, id: `018f0000-0000-7000-8000-${String(index).padStart(12, '0')}`, state: 'ON_SALE',
    }))
    mockAdminApi.listSecondhandReviewQueue.mockResolvedValueOnce({
      items: tooMany as never, nextCursor: 'page-201', hasMore: true,
    } as never)
    await wrapper.vm.openOrderDialog()
    expect(wrapper.vm.orderLoading).toBe(false)
    expect(wrapper.vm.orderError).toBeTruthy()
    expect(wrapper.vm.orderRows).toHaveLength(0)
    await wrapper.vm.submitListingOrder()
    expect(mockAdminApi.reorderSecondhandListings).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('媒体批签：一页只发一次批量调用（不再逐图 GET），rejected 落空串；整批失败明示警告', async () => {
    const mediaRow = { ...listingRow, mediaIds: ['m1', 'm2', 'm3'] }
    mockAdminApi.listSecondhandReviewQueue.mockResolvedValue({
      items: [mediaRow] as never, nextCursor: null, hasMore: false,
    } as never)
    mockAdminApi.getAdminMediaDownloadUrlsBatch.mockResolvedValue({
      urls: {
        m1: { url: 'https://signed/m1', expiresAt: '2026-11-20T10:00:00Z' },
        m2: { url: 'https://signed/m2', expiresAt: '2026-11-20T10:00:00Z' },
      },
      rejected: [{ mediaId: 'm3', errorCode: 'CONTENT_REVIEW_REQUIRED' }],
    } as never)
    const wrapper = await mountPage()
    await flushPromises()

    // 一页一次批量调用（旧实现逐图 GET 每行 N 次）
    expect(mockAdminApi.getAdminMediaDownloadUrlsBatch).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.getAdminMediaDownloadUrlsBatch).toHaveBeenCalledWith(['m1', 'm2', 'm3'], expect.anything())
    expect(wrapper.vm.rows[0].mediaUrls).toEqual(['https://signed/m1', 'https://signed/m2', ''])

    // 整批失败（如缺 media.review 权限）：明示警告，不再静默吞掉整页失败请求
    mockAdminApi.getAdminMediaDownloadUrlsBatch.mockRejectedValueOnce(new Error('403'))
    await wrapper.vm.reload()
    await flushPromises()
    const { ElMessage } = await import('element-plus')
    expect(vi.mocked(ElMessage.warning)).toHaveBeenCalled()
    expect(wrapper.vm.rows[0].mediaUrls).toEqual([])
    wrapper.unmount()
  })

  it('媒体权限前置门：已加载且无 media.review → 批签请求不发、列显示锁定提示；拖拽 drop 同位不动作', async () => {
    const { reloadPermissions } = await import('../../shared/permissions')
    const mediaRow = { ...listingRow, mediaIds: ['m1', 'm2'] }
    mockAdminApi.listSecondhandReviewQueue.mockResolvedValue({
      items: [mediaRow] as never, nextCursor: null, hasMore: false,
    } as never)

    // 注入"已加载且无 media.review"
    mockAuthApi.myPermissions.mockResolvedValue({ keys: [], permissions: [], source: 'BUILTIN' })
    await reloadPermissions(true)
    const wrapper = await mountPage()
    await flushPromises()

    // 权限门先于请求：批签 0 次（旧实现发 N 个注定 403 的请求再静默吞掉）
    expect(mockAdminApi.getAdminMediaDownloadUrlsBatch).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="media-gated"]').exists()).toBe(true)

    // 拖拽编排：dragstart 记起点，drop 同位不动作（换位语义与 moveOrderRow 共用一条路径）
    await wrapper.vm.openOrderDialog()
    expect(wrapper.vm.orderRows.map((r: { id: string }) => r.id)).toEqual([mediaRow.id])
    wrapper.vm.onOrderDragStart(0)
    wrapper.vm.onOrderDrop(0)
    expect(wrapper.vm.orderRows.map((r: { id: string }) => r.id)).toEqual([mediaRow.id])
    wrapper.unmount()
  })

  it('权限未加载（fail-open）：批签照常发出，不因权限抖动把图藏掉', async () => {
    mockAdminApi.getAdminMediaDownloadUrlsBatch.mockResolvedValue({
      urls: { m1: { url: 'https://signed/m1', expiresAt: '2026-11-20T10:00:00Z' } },
      rejected: [],
    } as never)
    const mediaRow = { ...listingRow, mediaIds: ['m1'] }
    mockAdminApi.listSecondhandReviewQueue.mockResolvedValue({
      items: [mediaRow] as never, nextCursor: null, hasMore: false,
    } as never)
    const wrapper = await mountPage()
    await flushPromises()
    expect(mockAdminApi.getAdminMediaDownloadUrlsBatch).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.rows[0].mediaUrls).toEqual(['https://signed/m1'])
    wrapper.unmount()
  })
})
