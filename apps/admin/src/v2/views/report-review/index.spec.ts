/**
 * 举报裁决工作台用例（论坛 P1-7 治理闭环的管理端入口）。
 *
 * 钉子：
 *  - 队列渲染四要素（目标/举报人/理由/状态）与状态标签；
 *  - 内容/评论提示举报折叠规则，用户/商品只记录举报结论；
 *  - 理由 <2 字符不发请求（进审计的下限在页面先把住）；确认后发 DECIDE 请求并刷新；
 *  - 失败走 describeActionFailure 展示服务端文案。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createGlobalConfig } from '@/test/mount-helper'
import { apiClient, V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ReportRow = Schemas['AdminReport']

const ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
const TARGET = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002'

const mockAdminApi = {
  listAdminReports: vi.fn(),
  decideReport: vi.fn(),
  getAdminComment: vi.fn(),
  getAdminContent: vi.fn(),
  getAdminDmReportEvidence: vi.fn(),
  getAdminMediaDownloadUrl: vi.fn(),
  getAdminUserDetail: vi.fn(),
  getAdminSecondhandListingDetail: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

// 媒体权限门用例要控制有效权限集：mock shared/permissions 的数据源（api/auth）
const mockAuthApi = vi.hoisted(() => ({ myPermissions: vi.fn() }))
vi.mock('../../api/auth', () => mockAuthApi)

// 被举报帖作者联动（V69）：目标预览里的作者跳 /v2/users?userId=… 的用户档案深链
const mockRouterPush = vi.fn()
vi.mock('vue-router', () => ({ useRouter: () => ({ push: mockRouterPush }) }))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { prompt: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))

// 页面使用测试挂载器安装的真实 zh-CN i18n，按用户可见事实断言文案。

function report(overrides: Partial<ReportRow> = {}): ReportRow {
  return {
    id: ID,
    targetType: 'COMMENT',
    targetId: TARGET,
    reporterId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0003',
    reason: 'SPAM',
    detail: '刷屏广告',
    status: 'FOLDED',
    createdAt: '2026-09-30T02:00:00Z',
    ...overrides,
  } as ReportRow
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig({
    stubs: {
      // 被举报帖作者联动链接（V69）：测试只关心跳转参数，链接本体渲染成原生 a
      ElLink: defineComponent({
        inheritAttrs: false,
        template: '<a v-bind="$attrs"><slot /></a>',
      }),
    },
  }))
  await flushPromises()
  return wrapper
}

type PageVm = {
  list: { rows: { value: ReportRow[] }; phase: { value: string }; busy: { value: boolean }; reload: () => Promise<void>; runAction: <T>(action: () => Promise<T>) => Promise<{ ok: boolean; value?: T; cause?: unknown }> }
  dialogVisible: boolean
  activeRow: ReportRow | null
  activeOutcome: string | null
  reason: string
  openDecision: (row: ReportRow, outcome: string) => void
  confirm: () => Promise<void>
  statusTag: (status: string) => string
  targetText: (row: ReportRow | null) => string
  targetVisible: boolean
  targetComment: { body: string } | null
  targetContent: { title?: string | null } | null
  targetUser: { displayName: string } | null
  targetListing: { title: string } | null
  targetDirectMessage: { body: string | null; contentState: string; auditLogId: string } | null
  targetError: string
  targetLoading: boolean
  targetCommentMedia: Array<{ mediaId: string; url: string }>
  mediaSignFailedCount: number
  openTarget: (row: ReportRow) => Promise<void>
  openContent: (contentId: string) => Promise<void>
  goTargetAuthor: (detail: unknown) => void
}

beforeEach(async () => {
  vi.restoreAllMocks()
  vi.clearAllMocks()
  const { resetPermissions } = await import('../../shared/permissions')
  resetPermissions()
  mockAdminApi.listAdminReports.mockResolvedValue({
    items: [report()],
    nextCursor: null,
    hasMore: false,
  })
  mockElMessageBox.prompt.mockResolvedValue({ value: '案件复核取证' })
})

describe('v2 举报裁决工作台', () => {
  it('队列渲染：行数据进列表（stub 表格不透传行，按 vm 数据断言）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.list.phase.value).toBe('success')
    expect(vm.list.rows.value).toHaveLength(1)
    expect(vm.list.rows.value[0].targetType).toBe('COMMENT')
    expect(vm.list.rows.value[0].reason).toBe('SPAM')
    expect(vm.statusTag('FOLDED')).toBe('danger')
    expect(vm.statusTag('PENDING')).toBe('warning')
    expect(vm.targetText(vm.list.rows.value[0])).toContain('评论 0197aaaa…')
    // 页头与状态域渲染（stub 表格区之外的真实模板）
    expect(wrapper.text()).toContain('举报裁决')
    wrapper.unmount()
  })

  it('驳回弹窗：警示"将解封被折叠评论"（唯一解封通道的后果必须可见）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDecision(vm.list.rows.value[0], 'REJECTED')
    expect(vm.activeOutcome).toBe('REJECTED')
    expect(vm.dialogVisible).toBe(true)
    await wrapper.vm.$nextTick()
    // 弹窗事实行绑定到当前举报行（不是上一行的残留）。
    expect(wrapper.text()).toContain('驳回将立即解除该对象上的举报折叠（评论恢复可见），请确认这是误报。')
    expect(wrapper.text()).toContain(ID)
    wrapper.unmount()
  })

  it('理由不足 2 字符：不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDecision(vm.list.rows.value[0], 'REJECTED')
    vm.reason = '  '
    await vm.confirm()
    expect(mockAdminApi.decideReport).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('确认裁决：decideReport 收到 outcome+reason，成功后提示审计 ID 并刷新', async () => {
    mockAdminApi.decideReport.mockResolvedValue({
      receiptId: ID, action: 'REPORT_REJECTED', state: 'APPLIED',
      auditLogId: 'audit-1', tenantId: '101', message: null, occurredAt: '2026-09-30T03:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDecision(vm.list.rows.value[0], 'REJECTED')
    vm.reason = '复核不构成违规'
    await vm.confirm()
    await flushPromises()
    expect(mockAdminApi.decideReport).toHaveBeenCalledWith(ID, { outcome: 'REJECTED', reason: '复核不构成违规' })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('audit-1'))
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('已执行'))
    expect(vm.dialogVisible).toBe(false)
    expect(mockAdminApi.listAdminReports).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('目标预览（B1.5）：评论举报拉取解密正文；跳承载内容复用 /admin/contents/{id}', async () => {
    mockAdminApi.getAdminComment.mockResolvedValue({
      commentId: TARGET, contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0004',
      body: '被举报的评论正文', state: 'HIDDEN_BY_REPORT', anonymous: false,
      createdAt: '2026-09-30T02:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openTarget(vm.list.rows.value[0])
    await flushPromises()

    expect(mockAdminApi.getAdminComment).toHaveBeenCalledWith(TARGET, { skipCache: true })
    expect(vm.targetVisible).toBe(true)
    expect(vm.targetComment?.body).toBe('被举报的评论正文')

    // 从评论预览跳承载内容：复用既有 /admin/contents/{id}（正文+媒体同抽屉）
    mockAdminApi.getAdminContent.mockResolvedValue({
      id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0004', kind: 'POST', moderationState: 'PUBLISHED',
      title: '承载帖', body: '承载正文', media: [], createdAt: '2026-09-30T01:00:00Z',
    })
    await vm.openContent('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0004')
    await flushPromises()
    expect(mockAdminApi.getAdminContent).toHaveBeenCalledWith('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0004', { skipCache: true })
    expect(vm.targetComment).toBeNull()
    expect(vm.targetContent?.title).toBe('承载帖')
    wrapper.unmount()
  })

  it('裁决失败：ElMessage.error 展示服务端文案', async () => {
    mockAdminApi.decideReport.mockRejectedValue(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 10_005, httpStatus: 409,
      message: '并发方已先行裁决', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDecision(vm.list.rows.value[0], 'UPHELD')
    vm.reason = '确认违规内容'
    await vm.confirm()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('并发方已先行裁决'))
    wrapper.unmount()
  })

  it('被举报帖作者联动（V69）：详情快照带 authorId 时跳用户档案；脱敏快照（无 authorId）不跳', async () => {
    mockAdminApi.getAdminContent.mockResolvedValue({
      id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0004', kind: 'POST', moderationState: 'PUBLISHED',
      title: '被举报帖', body: '被举报正文', media: [], createdAt: '2026-09-30T01:00:00Z',
      author: { authorId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0009', handle: 'author-1', masked: false },
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openTarget({ ...report(), targetType: 'CONTENT', targetId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0004' })
    await flushPromises()
    expect(vm.targetContent?.title).toBe('被举报帖')

    vm.goTargetAuthor(vm.targetContent)
    expect(mockRouterPush).toHaveBeenCalledWith({
      path: '/v2/users',
      query: { userId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0009' },
    })

    // AdminReport 行本身不带作者；详情脱敏时 authorId 缺席 → 没有事实就不跳
    mockRouterPush.mockClear()
    vm.goTargetAuthor({ author: { handle: 'someone', masked: true } })
    expect(mockRouterPush).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('媒体权限前置门：已加载且无 media.review → 配图 gate 提示且签发请求为零', async () => {
    const { reloadPermissions } = await import('../../shared/permissions')
    mockAuthApi.myPermissions.mockResolvedValue({ keys: ['forum.contents'], permissions: [], source: 'BUILTIN' })
    await reloadPermissions(true)
    mockAdminApi.getAdminComment.mockResolvedValue({
      id: TARGET, body: '评论正文', state: 'FOLDED', mediaIds: ['m1', 'm2'], createdAt: '2026-09-30T02:00:00Z',
    } as never)
    const wrapper = await mountPage()
    await wrapper.vm.openTarget(wrapper.vm.list.rows.value[0])
    await flushPromises()

    expect(wrapper.text()).toContain('无媒体查看权限')
    expect(mockAdminApi.getAdminMediaDownloadUrl).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('有权限：配图正常签发，失败张数如实可数（缺席≠没图，A11 遗漏项钉子）', async () => {
    const { reloadPermissions } = await import('../../shared/permissions')
    mockAuthApi.myPermissions.mockResolvedValue({ keys: ['forum.contents', 'media.review'], permissions: [], source: 'BUILTIN' })
    await reloadPermissions(true)
    mockAdminApi.getAdminComment.mockResolvedValue({
      id: TARGET, body: '评论正文', state: 'FOLDED', mediaIds: ['m1', 'm2'], createdAt: '2026-09-30T02:00:00Z',
    } as never)
    mockAdminApi.getAdminMediaDownloadUrl.mockImplementation(async (mediaId: string) => {
      if (mediaId === 'm2') throw new Error('sign failed')
      return { mediaId, url: `https://signed/${mediaId}` } as never
    })
    const wrapper = await mountPage()
    await wrapper.vm.openTarget(wrapper.vm.list.rows.value[0])
    await flushPromises()

    expect(wrapper.vm.targetCommentMedia).toHaveLength(1)
    expect(wrapper.find('[data-test="media-sign-failed"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('无法签出')
    wrapper.unmount()
  })
})

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason: unknown) => void
  const promise = new Promise<T>((yes, no) => { resolve = yes; reject = no })
  return { promise, resolve, reject }
}

async function permissions(keys: string[]) {
  mockAuthApi.myPermissions.mockResolvedValue({ keys, permissions: [], source: 'BUILTIN' })
  const { reloadPermissions } = await import('../../shared/permissions')
  await reloadPermissions(true)
}

describe('混合举报预览与请求隔离', () => {
  it('四类标签分别显示帖子、评论、用户、商品', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    for (const [kind, label] of [['CONTENT', '帖子'], ['COMMENT', '评论'], ['USER', '用户'], ['LISTING', '商品'], ['DIRECT_MESSAGE', '私信消息']] as const) {
      expect(vm.targetText(report({ targetType: kind as ReportRow['targetType'] }))).toContain(label)
    }
    wrapper.unmount()
  })

  it('用户只调用专项账号概览，展示状态和原因', async () => {
    await permissions(['forum.reports', 'users.read'])
    mockAdminApi.getAdminUserDetail.mockResolvedValue({ userId: TARGET, displayName: '举报账号', banned: true, banReason: '封禁事实', mutedNow: true, muteReason: '禁言事实' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openTarget(report({ targetType: 'USER' as ReportRow['targetType'] }))
    expect(mockAdminApi.getAdminUserDetail).toHaveBeenCalledWith(TARGET, { skipCache: true })
    expect(mockAdminApi.getAdminComment).not.toHaveBeenCalled()
    expect(vm.targetUser?.displayName).toBe('举报账号')
    expect(wrapper.text()).toContain('封禁事实')
    expect(wrapper.text()).toContain('禁言事实')
    wrapper.unmount()
  })

  it('商品复用管理详情，展示下架状态、卖家、分单位价格和正文', async () => {
    await permissions(['forum.reports', 'secondhand.review'])
    mockAdminApi.getAdminSecondhandListingDetail.mockResolvedValue({ listing: { id: TARGET, title: '被举报商品', description: '商品事实正文', state: 'REMOVED', seller: { handle: '真实卖家' }, priceAmountMinor: 1234, currency: 'CNY', mediaIds: [] } })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openTarget(report({ targetType: 'LISTING' as ReportRow['targetType'] }))
    expect(mockAdminApi.getAdminSecondhandListingDetail).toHaveBeenCalledWith(TARGET, {}, { skipCache: true })
    expect(mockAdminApi.getAdminComment).not.toHaveBeenCalled()
    expect(vm.targetListing?.title).toBe('被举报商品')
    expect(wrapper.text()).toContain('商品事实正文')
    expect(wrapper.text()).toContain('真实卖家')
    expect(wrapper.text()).toContain('12.34')
    expect(wrapper.text()).toContain('已下架')
    wrapper.unmount()
  })

  it('私信证据按举报 ID 定位，权限通过后先收集理由再读取并显示审计回执', async () => {
    await permissions(['forum.reports', 'users.dm-view'])
    mockAdminApi.getAdminDmReportEvidence.mockResolvedValue({
      messageId: TARGET, senderId: 'sender-1', body: '不当私信正文', sentAt: '2026-11-30T00:00:00Z',
      contentState: 'AVAILABLE', attachmentPresent: false, auditLogId: 'audit-1',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openTarget(report({ targetType: 'DIRECT_MESSAGE', id: ID }))
    expect(mockElMessageBox.prompt).toHaveBeenCalled()
    expect(mockAdminApi.getAdminDmReportEvidence).toHaveBeenCalledWith(ID, '案件复核取证', { skipCache: true })
    expect(vm.targetDirectMessage?.body).toBe('不当私信正文')
    expect(wrapper.text()).toContain('不当私信正文')
    expect(wrapper.text()).toContain('audit-1')
    wrapper.unmount()
  })

  it.each(['CONTENT', 'COMMENT', 'USER', 'LISTING', 'DIRECT_MESSAGE'] as const)('%s 缺专项权限时可理解提示且零详情请求', async (kind) => {
    await permissions(['forum.reports'])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openTarget(report({ targetType: kind as ReportRow['targetType'] }))
    expect(vm.targetError).toContain('权限')
    for (const read of [mockAdminApi.getAdminContent, mockAdminApi.getAdminComment, mockAdminApi.getAdminUserDetail, mockAdminApi.getAdminSecondhandListingDetail, mockAdminApi.getAdminDmReportEvidence]) expect(read).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it.each([403, 404, 503])('详情 %i 失败如实展示，下次成功不残留错误', async (httpStatus) => {
    mockAdminApi.getAdminUserDetail.mockRejectedValueOnce(new V2ApiError({ code: 'RESOURCE_NOT_FOUND', number: 10004, httpStatus, message: `详情失败${httpStatus}`, traceId: 'preview', retryable: false, details: {}, envelope: true }))
    mockAdminApi.getAdminContent.mockResolvedValue({ id: TARGET, title: '正常目标', body: '正文', media: [] })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openTarget(report({ targetType: 'USER' as ReportRow['targetType'] }))
    expect(vm.targetError).toContain(`详情失败${httpStatus}`)
    await vm.openContent(TARGET)
    expect(vm.targetError).toBe('')
    expect(vm.targetContent?.title).toBe('正常目标')
    wrapper.unmount()
  })

  it('先开评论后开帖子，评论晚返回不覆盖帖子或继续签发图片', async () => {
    const slow = deferred<unknown>()
    mockAdminApi.getAdminComment.mockReturnValue(slow.promise)
    mockAdminApi.getAdminContent.mockResolvedValue({ id: 'new', title: '新目标', body: '新正文', media: [] })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    const first = vm.openTarget(report())
    await vm.openTarget(report({ targetType: 'CONTENT', targetId: 'new' }))
    slow.resolve({ body: '旧评论', mediaIds: ['old-media'] })
    await first
    expect(vm.targetContent?.title).toBe('新目标')
    expect(vm.targetComment).toBeNull()
    expect(mockAdminApi.getAdminMediaDownloadUrl).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('关闭抽屉让慢返回失效', async () => {
    const slow = deferred<unknown>()
    mockAdminApi.getAdminContent.mockReturnValue(slow.promise)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    const pending = vm.openTarget(report({ targetType: 'CONTENT' }))
    vm.targetVisible = false
    await wrapper.vm.$nextTick()
    slow.resolve({ title: '已关闭对象', body: '旧正文', media: [] })
    await pending
    expect(vm.targetContent).toBeNull()
    expect(vm.targetVisible).toBe(false)
    expect(vm.targetLoading).toBe(false)
    wrapper.unmount()
  })

  it.each(['school', 'account'])('%s 作用域改变后旧响应不展示', async () => {
    let scope = 'account-a:school-a'
    vi.spyOn(apiClient, 'cacheScope').mockImplementation(() => scope)
    const slow = deferred<unknown>()
    mockAdminApi.getAdminContent.mockReturnValue(slow.promise)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    const pending = vm.openTarget(report({ targetType: 'CONTENT' }))
    scope = 'account-b:school-b'
    slow.resolve({ title: '旧学校账号正文', body: '旧正文', media: [] })
    await pending
    expect(vm.targetContent).toBeNull()
    expect(vm.targetLoading).toBe(false)
    wrapper.unmount()
  })

  it('已展示详情在权限变更时立即清空，旧响应不能重现', async () => {
    await permissions(['forum.contents'])
    mockAdminApi.getAdminContent.mockResolvedValueOnce({ title: '已展示详情', media: [] })
    const slow = deferred<unknown>()
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openTarget(report({ targetType: 'CONTENT' }))
    mockAdminApi.getAdminContent.mockReturnValueOnce(slow.promise)
    const pending = vm.openTarget(report({ targetType: 'CONTENT' }))
    await permissions(['forum.reports'])
    slow.resolve({ title: '过期权限正文', media: [] })
    await pending
    expect(vm.targetContent).toBeNull()
    expect(vm.targetVisible).toBe(false)
    wrapper.unmount()
  })

  it('旧图片签发的失败计数与 URL 不污染新目标', async () => {
    const slowMedia = deferred<unknown>()
    mockAdminApi.getAdminComment.mockResolvedValue({ body: '评论', mediaIds: ['old-image'] })
    mockAdminApi.getAdminMediaDownloadUrl.mockReturnValue(slowMedia.promise)
    mockAdminApi.getAdminContent.mockResolvedValue({ title: '新帖子', media: [] })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    const pending = vm.openTarget(report())
    await flushPromises()
    await vm.openTarget(report({ targetType: 'CONTENT' }))
    slowMedia.reject(new Error('old image failed'))
    await pending
    expect(vm.targetCommentMedia).toEqual([])
    expect(vm.mediaSignFailedCount).toBe(0)
    expect(vm.targetContent?.title).toBe('新帖子')
    wrapper.unmount()
  })

  it('旧详情请求失败不会盖住新对象成功状态', async () => {
    const old = deferred<unknown>()
    mockAdminApi.getAdminComment.mockReturnValue(old.promise)
    mockAdminApi.getAdminUserDetail.mockResolvedValue({ userId: TARGET, displayName: '当前账号', banned: false, mutedNow: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    const pending = vm.openTarget(report())
    await vm.openTarget(report({ targetType: 'USER' }))
    old.reject(new Error('旧评论失败'))
    await pending
    expect(vm.targetError).toBe('')
    expect(vm.targetUser?.displayName).toBe('当前账号')
    expect(vm.targetLoading).toBe(false)
    wrapper.unmount()
  })

  it('已展示的正文和图片在撤回权限后立即清空', async () => {
    await permissions(['forum.contents', 'media.review'])
    mockAdminApi.getAdminComment.mockResolvedValue({ body: '权限内正文', mediaIds: ['image'] })
    mockAdminApi.getAdminMediaDownloadUrl.mockResolvedValue({ url: 'https://signed/image' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openTarget(report())
    expect(vm.targetCommentMedia).toHaveLength(1)
    await permissions(['forum.reports'])
    expect(vm.targetVisible).toBe(false)
    expect(vm.targetComment).toBeNull()
    expect(vm.targetCommentMedia).toEqual([])
    wrapper.unmount()
  })

  it('关闭抽屉后旧图片签发成功不会写回 URL', async () => {
    const old = deferred<unknown>()
    mockAdminApi.getAdminComment.mockResolvedValue({ body: '旧评论', mediaIds: ['image'] })
    mockAdminApi.getAdminMediaDownloadUrl.mockReturnValue(old.promise)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    const pending = vm.openTarget(report())
    await flushPromises()
    vm.targetVisible = false
    old.resolve({ url: 'https://signed/old' })
    await pending
    expect(vm.targetCommentMedia).toEqual([])
    expect(vm.mediaSignFailedCount).toBe(0)
    expect(vm.targetComment).toBeNull()
    wrapper.unmount()
  })

  it('有权限的商品图片可签发，单张失败如实计数', async () => {
    await permissions(['secondhand.review', 'media.review'])
    mockAdminApi.getAdminSecondhandListingDetail.mockResolvedValue({ listing: { title: '商品', state: 'SOLD', seller: { handle: '卖家' }, mediaIds: ['ok', 'bad'] } })
    mockAdminApi.getAdminMediaDownloadUrl.mockImplementation(async (id: string) => {
      if (id === 'bad') throw new Error('media failed')
      return { url: 'https://signed/ok' }
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openTarget(report({ targetType: 'LISTING' }))
    expect(vm.targetCommentMedia).toEqual([{ mediaId: 'ok', url: 'https://signed/ok' }])
    expect(vm.mediaSignFailedCount).toBe(1)
    expect(wrapper.find('[data-test="media-sign-failed"]').text()).toContain('1')
    expect(wrapper.text()).toContain('已售出')
    wrapper.unmount()
  })

  it('无 users.read 时作者深链不导航且不读取档案', async () => {
    await permissions(['forum.contents'])
    mockAdminApi.getAdminContent.mockResolvedValue({ title: '帖子', media: [], author: { authorId: TARGET, handle: '作者' } })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openTarget(report({ targetType: 'CONTENT' }))
    vm.goTargetAuthor(vm.targetContent)
    expect(mockRouterPush).not.toHaveBeenCalled()
    expect(mockAdminApi.getAdminUserDetail).not.toHaveBeenCalled()
    expect(wrapper.find('a').exists()).toBe(false)
    wrapper.unmount()
  })

  it('理由超过 500 字符时不发送裁决', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDecision(report({ targetType: 'USER' }), 'UPHELD')
    vm.reason = '理'.repeat(501)
    await vm.confirm()
    expect(mockAdminApi.decideReport).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('500'))
    wrapper.unmount()
  })

  it('商品图片无媒体权限不签发，并展示权限提示', async () => {
    await permissions(['secondhand.review'])
    mockAdminApi.getAdminSecondhandListingDetail.mockResolvedValue({ listing: { title: '商品', state: 'REMOVED', priceAmountMinor: 100, currency: 'CNY', seller: {}, mediaIds: ['image'] } })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openTarget(report({ targetType: 'LISTING' as ReportRow['targetType'] }))
    expect(mockAdminApi.getAdminMediaDownloadUrl).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('无媒体查看权限')
    wrapper.unmount()
  })

  it.each(['USER', 'LISTING'] as const)('%s 驳回只记录结论，不显示解封承诺，成功仍刷新', async (kind) => {
    mockAdminApi.decideReport.mockResolvedValue({ state: 'APPLIED', auditLogId: 'mixed-audit' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDecision(report({ targetType: kind as ReportRow['targetType'] }), 'REJECTED')
    await wrapper.vm.$nextTick()
    expect(wrapper.find('.v2-report-review__dialog-warn').text()).toContain('仅记录举报结论')
    expect(wrapper.find('.v2-report-review__dialog-warn').text()).not.toContain('解除')
    vm.reason = '复核事实'
    await vm.confirm()
    expect(mockAdminApi.decideReport).toHaveBeenCalledWith(ID, { outcome: 'REJECTED', reason: '复核事实' })
    expect(mockAdminApi.listAdminReports).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })
})
