/**
 * 反馈工单页（V2）交互测试。
 *
 * 核心是"页面文案必须与服务端落点一致"：
 * reply 文本必填且**自 V36 起有落点**（feedback_ticket.reply_ciphertext）→ 成功文案说
 *   "状态推进 + 说明已保存"（不再谎称"不落库"，那与同页渲染的 repliedAt 列自相矛盾）；
 * RESOLVED/REJECTED 自 V166 起分别落 feedback_ticket.outcome，页面给出两个按钮，
 * 结单结论通过 Feedback.outcome 回显；状态守卫仍按服务端语义（OPEN/HANDLING 可结单）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type FeedbackRow = Schemas['Feedback']

const mockAdminApi = {
  listFeedback: vi.fn(),
  replyFeedback: vi.fn(),
  getFeedbackDetail: vi.fn(),
  getFeedbackFollowUp: vi.fn(),
  getFeedbackHandling: vi.fn(),
  listFeedbackAssignees: vi.fn(),
  updateFeedbackHandling: vi.fn(),
  linkFeedbackDmEvidence: vi.fn(),
  getFeedbackDmEvidence: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()

const ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'

function row(overrides: Partial<FeedbackRow> = {}): FeedbackRow {
  return {
    id: ID,
    tenantId: '101',
    submitterUserId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1',
    category: 'BUG',
    state: 'OPEN',
    createdAt: '2026-09-18T02:30:00Z',
    ...overrides,
  }
}

function pageBody(items: FeedbackRow[]): Schemas['FeedbackListResponse'] {
  return { items, nextCursor: null, hasMore: false }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listFeedback.mockResolvedValue(pageBody([row()]))
  // 受理后落在行上的真状态是 HANDLING（feedback_ticket.state 没有 IN_PROGRESS 那一格）
  mockAdminApi.replyFeedback.mockResolvedValue(row({ state: 'HANDLING' }))
  mockAdminApi.getFeedbackDetail.mockResolvedValue(row({ content: '支付页白屏', reply: '已修复，请更新到最新版本' }))
  mockAdminApi.getFeedbackFollowUp.mockResolvedValue({ supplements: [], canSupplement: true })
  mockAdminApi.getFeedbackHandling.mockResolvedValue({ version: 2, overdue: false })
  mockAdminApi.listFeedbackAssignees.mockResolvedValue({ items: [] })
  mockAdminApi.linkFeedbackDmEvidence.mockResolvedValue({ feedbackId: ID, reportId: ID, auditLogId: ID })
  mockAdminApi.getFeedbackDmEvidence.mockResolvedValue({
    feedbackId: ID, sourceMessageId: ID, senderId: ID, body: '退款协商消息', sentAt: '2026-11-30T00:00:00Z',
    contentState: 'AVAILABLE', attachmentPresent: false, auditLogId: ID,
  })
})

describe('反馈工单页（V2）', () => {
  it('仅在关联二手客服工单中加载处理人，按当前版本升级逾期工单', async () => {
    mockAdminApi.getFeedbackFollowUp.mockResolvedValueOnce({
      source: { id: 'trade-order-id', type: 'SECONDHAND_ORDER' }, supplements: [], canSupplement: true,
    })
    mockAdminApi.getFeedbackHandling.mockResolvedValueOnce({ version: 2, overdue: true })
    mockAdminApi.updateFeedbackHandling.mockResolvedValueOnce({ assigneeId: ID, version: 3, overdue: true })
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(row())
    await flushPromises()
    expect(mockAdminApi.getFeedbackHandling).toHaveBeenCalledWith(ID)
    await wrapper.vm.searchHandlingAssignees('  同校客服  ')
    expect(mockAdminApi.listFeedbackAssignees).toHaveBeenCalledWith('同校客服')
    wrapper.vm.handlingReason = '  逾期，需接续处理  '
    wrapper.vm.handlingAssignee = ID
    await wrapper.vm.saveHandling('ESCALATE')
    expect(mockAdminApi.updateFeedbackHandling).toHaveBeenCalledWith(ID, {
      expectedVersion: 2, action: 'ESCALATE', assigneeId: ID, reason: '逾期，需接续处理',
    })
    expect(wrapper.vm.handling.version).toBe(3)
    await wrapper.vm.openDetail(row())
    await flushPromises()
    expect(mockAdminApi.getFeedbackHandling).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })
  it('切换首次响应逾期筛选时重新查询服务端', async () => {
    const wrapper = await mountPage()
    wrapper.vm.responseOverdueOnly = true
    await flushPromises()
    expect(mockAdminApi.listFeedback).toHaveBeenLastCalledWith(expect.objectContaining({ responseOverdueOnly: true }))
    wrapper.vm.responseOverdueOnly = false
    wrapper.vm.resolutionOverdueOnly = true
    await flushPromises()
    expect(mockAdminApi.listFeedback).toHaveBeenLastCalledWith(expect.objectContaining({ resolutionOverdueOnly: true }))
    wrapper.unmount()
  })
  it('在普通工单详情读取关联来源和提交人说明', async () => {
    mockAdminApi.getFeedbackFollowUp.mockResolvedValueOnce({ source: { id: 'trade-order-id', type: 'SECONDHAND_ORDER' },
      supplements: [{ id: 'note-1', body: '提交人添加的说明', createdAt: '2026-12-07T04:00:00Z' }], canSupplement: false })
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(row())
    await flushPromises()
    expect(mockAdminApi.getFeedbackFollowUp).toHaveBeenCalledWith(ID)
    expect(mockAdminApi.getFeedbackDmEvidence).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('trade-order-id')
    expect(wrapper.text()).toContain('提交人添加的说明')
    wrapper.unmount()
  })
  it('查看详情：按 id 取正文与已有回复；失败如实显示，不把空正文当事实', async () => {
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(wrapper.vm.list.rows.value[0])
    await flushPromises()
    expect(mockAdminApi.getFeedbackDetail).toHaveBeenCalledWith(ID)
    expect(wrapper.vm.detailRow.content).toBe('支付页白屏')
    expect(wrapper.vm.detailRow.reply).toBe('已修复，请更新到最新版本')
    expect(wrapper.vm.detailError).toBe('')

    mockAdminApi.getFeedbackDetail.mockRejectedValueOnce(new Error('boom'))
    await wrapper.vm.openDetail(row())
    await flushPromises()
    expect(wrapper.vm.detailError).not.toBe('')
    expect(wrapper.vm.detailRow).toBeNull()
    wrapper.unmount()
  })

  it('客服取证只关联报告案件并按工单读取单条消息，关联和读取都要求理由', async () => {
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(wrapper.vm.list.rows.value[0])
    wrapper.vm.dmReportId = ID
    wrapper.vm.dmReason = '核实工单所述骚扰消息'
    await wrapper.vm.linkEvidence()
    await wrapper.vm.readEvidence()
    expect(mockAdminApi.linkFeedbackDmEvidence).toHaveBeenCalledWith(ID, {
      reportId: ID, reason: '核实工单所述骚扰消息',
    })
    expect(mockAdminApi.getFeedbackDmEvidence).toHaveBeenCalledWith(ID, '核实工单所述骚扰消息')
    expect(wrapper.vm.evidenceMessage.body).toBe('退款协商消息')

    wrapper.vm.dmReason = ' '
    await wrapper.vm.readEvidence()
    expect(mockAdminApi.getFeedbackDmEvidence).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.evidenceError).toBe('请填写举报案件 ID 和至少 2 个字符的理由')
    wrapper.unmount()
  })

  it('首屏带契约 state 参数；服务端已参与查询，页面不再声明本地筛选', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listFeedback).toHaveBeenCalledWith({ state: undefined, limit: 20 })
    expect(wrapper.vm.list.localNote.value,
            '条目已摘 = 不该再有本地筛选口径（那行字是在告诉管理员服务端没筛）').toBe('')
    wrapper.unmount()
  })

  it('受理 OPEN 工单：state=IN_PROGRESS，reply 原样（去空白）提交', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'IN_PROGRESS')
    wrapper.vm.reply = '  已排期修复，按工单流程受理  '
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.replyFeedback).toHaveBeenCalledWith({
      feedbackId: ID,
      reply: '已排期修复，按工单流程受理',
      state: 'IN_PROGRESS',
    })
    wrapper.unmount()
  })

  it('成功文案同时说状态推进与说明已保存（V36 起 reply 有落点，不再声称"不落库"）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'IN_PROGRESS')
    wrapper.vm.reply = '已受理'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockElMessage.success).toHaveBeenCalledWith('工单状态已推进为 处理中，处置说明已保存')
    // 回归守卫：旧文案"（处置说明当前不落库）"与同页渲染的 repliedAt 列自相矛盾
    // （列表「回复时间」列只在回复入库后才被填充），说"不落库"会诱导管理员敷衍填写。
    expect(mockElMessage.success.mock.calls[0][0]).not.toContain('不落库')
    expect(mockAdminApi.listFeedback).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('说明为空：不发请求（服务端非空校验）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'IN_PROGRESS')
    await wrapper.vm.confirm()
    expect(mockAdminApi.replyFeedback).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('处置说明不能为空（服务端非空校验）')
    expect(wrapper.vm.list.phase.value).not.toBe('submitting')
    wrapper.unmount()
  })

  it('已受理且未回复的工单可以先回复，已回复的工单不能重复首响', async () => {
    const unanswered = row({ state: 'HANDLING' })
    mockAdminApi.listFeedback.mockResolvedValue(pageBody([unanswered]))
    const wrapper = await mountPage()
    wrapper.vm.openAction(unanswered, 'IN_PROGRESS')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.vm.reply = '已收到，正在核实'
    await wrapper.vm.confirm()
    expect(mockAdminApi.replyFeedback).toHaveBeenCalledWith({ feedbackId: ID, reply: '已收到，正在核实', state: 'IN_PROGRESS' })
    wrapper.vm.openAction(row({ state: 'HANDLING', repliedAt: '2026-09-18T03:30:00Z' }), 'IN_PROGRESS')
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(mockElMessage.warning).toHaveBeenCalledWith('当前状态下不可执行该操作')
    wrapper.unmount()
  })

  it('结单和驳回覆盖开放与已受理工单', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.closable(row({ state: 'HANDLING' }))).toBe(true)
    expect(wrapper.vm.closable(row({ state: 'OPEN' }))).toBe(true)
    expect(wrapper.vm.closable(row({ state: 'CLOSED' }))).toBe(false)
    wrapper.unmount()
  })

  it('结单：state=RESOLVED，结论落 outcome=RESOLVED（已受理的工单也要按得动）', async () => {
    // 以前这里种的是 IN_PROGRESS —— 那一格根本不会出现在行上，于是「结单」按钮对已受理工单永远不可点，
    // 用例还全绿：真正的行状态 HANDLING 从没被测过。
    mockAdminApi.listFeedback.mockResolvedValue(pageBody([row({ state: 'HANDLING' })]))
    mockAdminApi.replyFeedback.mockResolvedValue(row({ state: 'CLOSED', outcome: 'RESOLVED' }))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'RESOLVED')
    wrapper.vm.reply = '问题已修复并复核'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.replyFeedback).toHaveBeenCalledWith({ feedbackId: ID, reply: '问题已修复并复核', state: 'RESOLVED' })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('已解决'))
    wrapper.unmount()
  })

  it('驳回：state=REJECTED 与结单走不同按钮，回显 outcome=REJECTED', async () => {
    mockAdminApi.listFeedback.mockResolvedValue(pageBody([row({ state: 'HANDLING' })]))
    mockAdminApi.replyFeedback.mockResolvedValue(row({ state: 'CLOSED', outcome: 'REJECTED' }))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'REJECTED')
    wrapper.vm.reply = '证据不足，不予处理'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.replyFeedback).toHaveBeenCalledWith({
      feedbackId: ID,
      reply: '证据不足，不予处理',
      state: 'REJECTED',
    })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('已驳回'))
    expect(wrapper.vm.feedbackOutcomeText('REJECTED')).toBe('已驳回')
    expect(wrapper.vm.feedbackOutcomeTag('REJECTED')).toBe('danger')
    wrapper.unmount()
  })

  it('404 RESOURCE_NOT_FOUND：他校工单不可见时按 notFound 呈现，不静默', async () => {
    mockAdminApi.replyFeedback.mockRejectedValueOnce(new V2ApiError({
      code: 'RESOURCE_NOT_FOUND', number: 40_400, httpStatus: 404, message: '工单不存在或不可见',
      traceId: 'tr-4', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'IN_PROGRESS')
    wrapper.vm.reply = '已受理'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('工单不存在或不可见'))
    expect(wrapper.vm.list.phase.value).toBe('success')
    wrapper.unmount()
  })

  it('换状态是带参数重新打服务端，不是在已加载行里自己筛', async () => {
    mockAdminApi.listFeedback.mockResolvedValue(pageBody([
      row(),
      row({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', state: 'IN_PROGRESS' }),
    ]))
    const wrapper = await mountPage()
    const before = mockAdminApi.listFeedback.mock.calls.length

    wrapper.vm.stateFilter = 'IN_PROGRESS'
    await flushPromises()

    expect(mockAdminApi.listFeedback.mock.calls.length, '换筛选必须重新打一次服务端').toBe(before + 1)
    expect(mockAdminApi.listFeedback).toHaveBeenLastCalledWith(expect.objectContaining({ state: 'IN_PROGRESS' }))
    expect(wrapper.vm.list.rows.value,
            '行由服务端筛；替身照样回两行时页面不许自己再筛一遍——那会掩盖"服务端根本没筛"这个事实')
      .toHaveLength(2)
    expect(wrapper.vm.shortId(undefined)).toBe('—')
    wrapper.unmount()
  })

  it('关闭/驳回走「更多操作」：未知命令不误开，两个终态命令仍走同一状态守卫', async () => {
    mockAdminApi.listFeedback.mockResolvedValue(pageBody([row()]))
    const wrapper = await mountPage()
    const pending = wrapper.vm.list.rows.value[0]

    expect(wrapper.vm.dialogVisible).toBe(false)
    wrapper.vm.rowCommand(pending)('UNKNOWN')
    expect(wrapper.vm.dialogVisible).toBe(false)

    wrapper.vm.rowCommand(pending)('RESOLVED')
    expect(wrapper.vm.activeState).toBe('RESOLVED')
    expect(wrapper.vm.dialogVisible).toBe(true)

    wrapper.vm.dialogVisible = false
    wrapper.vm.rowCommand(pending)('REJECTED')
    expect(wrapper.vm.activeState).toBe('REJECTED')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.unmount()
  })
})
