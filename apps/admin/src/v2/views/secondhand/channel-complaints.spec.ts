import { describe, expect, it, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import Complaints from './channel-complaints.vue'

vi.mock('element-plus', async (importOriginal) => {
  const module = await importOriginal<typeof import('element-plus')>()
  return { ...module, ElMessageBox: { alert: vi.fn() } }
})

vi.mock('@/v2/api/secondhandChannelComplaints', () => ({
  listSecondhandChannelComplaints: vi.fn(), getSecondhandChannelComplaint: vi.fn(),
  registerSecondhandChannelComplaint: vi.fn(), updateSecondhandChannelComplaint: vi.fn(),
  listSecondhandChannelComplaintAssignees: vi.fn(),
  getSecondhandChannelComplaintPolicy: vi.fn(), updateSecondhandChannelComplaintPolicy: vi.fn(),
}))

const api = vi.mocked(await import('@/v2/api/secondhandChannelComplaints'), true)

const entry = {
  id: '0197a000-0000-7000-8000-000000000001', version: 1, channel: 'WECHAT', merchantRef: 'merchant-A',
  complaintRef: 'wx-case-01', localStatus: 'OPEN', linkedOrder: undefined, channelObservation: undefined,
  createdBy: '0197a000-0000-7000-8000-000000000002', createdAt: '2026-12-05T00:00:00Z',
  updatedBy: '0197a000-0000-7000-8000-000000000002', updatedAt: '2026-12-05T00:00:00Z',
}

beforeEach(() => {
  api.listSecondhandChannelComplaints.mockReset()
  api.getSecondhandChannelComplaint.mockReset()
  api.registerSecondhandChannelComplaint.mockReset()
  api.updateSecondhandChannelComplaint.mockReset()
  api.listSecondhandChannelComplaintAssignees.mockReset()
  api.getSecondhandChannelComplaintPolicy.mockReset()
  api.updateSecondhandChannelComplaintPolicy.mockReset()
  api.listSecondhandChannelComplaintAssignees.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  api.getSecondhandChannelComplaintPolicy.mockResolvedValue({ channel: null, merchantRef: null, enabled: false,
    responseMinutes: null, escalationAssignee: null, version: 0, effective: null } as never)
  api.updateSecondhandChannelComplaintPolicy.mockResolvedValue({ channel: null, merchantRef: null, enabled: false,
    responseMinutes: null, escalationAssignee: null, version: 1, effective: null } as never)
  api.listSecondhandChannelComplaints.mockResolvedValue({ items: [entry], nextCursor: null, hasMore: false } as never)
  api.getSecondhandChannelComplaint.mockResolvedValue(entry as never)
  api.registerSecondhandChannelComplaint.mockResolvedValue(entry as never)
  api.updateSecondhandChannelComplaint.mockResolvedValue({ ...entry, version: 2 } as never)
})

async function mountPage() {
  const wrapper = mount(Complaints, createGlobalConfig())
  await flushPromises()
  return wrapper
}

describe('二手渠道投诉收件箱', () => {
  it('按学校、渠道和商户读取并保存当前作用域策略', async () => {
    api.getSecondhandChannelComplaintPolicy.mockResolvedValueOnce({ channel: null, merchantRef: null, enabled: false,
      responseMinutes: null, escalationAssignee: null, version: 0, effective: null } as never)
      .mockResolvedValueOnce({ channel: 'WECHAT', merchantRef: 'merchant-A',
      enabled: true, responseMinutes: 45, escalationAssignee: entry.createdBy, version: 3,
      effective: { enabled: true, responseAfter: 'PT45M', escalationAssignee: entry.createdBy,
        sourceChannel: 'WECHAT', sourceMerchantRef: 'merchant-A' } } as never)
    const wrapper = await mountPage()
    await wrapper.vm.openPolicy()
    expect(api.getSecondhandChannelComplaintPolicy).toHaveBeenCalledWith({})
    wrapper.vm.policyScope.channel = 'WECHAT'
    wrapper.vm.policyScope.merchantRef = 'merchant-A'
    await wrapper.vm.loadPolicy()
    expect(api.getSecondhandChannelComplaintPolicy).toHaveBeenLastCalledWith({ channel: 'WECHAT', merchantRef: 'merchant-A' })
    wrapper.vm.policyForm.reason = '配置商户默认响应时限'
    wrapper.vm.policyForm.escalationAssignee = entry.createdBy
    await wrapper.vm.savePolicy()
    expect(api.updateSecondhandChannelComplaintPolicy).toHaveBeenCalledWith({
      channel: 'WECHAT', merchantRef: 'merchant-A', enabled: true, responseMinutes: 45,
      escalationAssignee: entry.createdBy, expectedVersion: 3, reason: '配置商户默认响应时限',
    })
    wrapper.unmount()
  })

  it('新商户策略加载失败时禁止保存上一作用域的设置', async () => {
    const wrapper = await mountPage()
    await wrapper.vm.openPolicy()
    wrapper.vm.policyScope.channel = 'WECHAT'
    wrapper.vm.policyScope.merchantRef = 'merchant-A'
    api.getSecondhandChannelComplaintPolicy.mockRejectedValueOnce(new Error('request failed'))
    await wrapper.vm.loadPolicy()
    wrapper.vm.policyForm.reason = '保存本商户策略'
    await wrapper.vm.savePolicy()
    expect(api.updateSecondhandChannelComplaintPolicy).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('按逾期筛选，选择本校候选负责人并提交人工升级', async () => {
    const handling = { assigneeId: entry.createdBy, responseDueAt: '2026-12-10T04:00:00Z', overdue: true }
    const channelObservation = { status: 'RECEIVED', sourceRef: 'wx-verify-01', verifiedAt: entry.createdAt,
      verifiedBy: entry.createdBy } as const
    const linkedOrder = { id: entry.id, orderNo: 'SH-1001' }
    const assigned = { ...entry, handling, channelObservation, linkedOrder } as const
    const newAssignee = '0197a000-0000-7000-8000-000000000009'
    api.getSecondhandChannelComplaint.mockResolvedValue(assigned)
    api.listSecondhandChannelComplaintAssignees.mockResolvedValue({ items: [{ id: newAssignee, displayName: '校内客服' }],
      nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    wrapper.vm.overdueOnly = true
    await wrapper.vm.reload()
    expect(api.listSecondhandChannelComplaints).toHaveBeenLastCalledWith({ limit: 50, overdueOnly: true })
    await wrapper.vm.openDetail(assigned)
    await wrapper.vm.searchAssignees('校内')
    expect(api.listSecondhandChannelComplaintAssignees).toHaveBeenCalledWith({ q: '校内', limit: 20 })
    expect(wrapper.vm.assigneeOptions).toEqual([{ id: newAssignee, displayName: '校内客服' }])
    Object.assign(wrapper.vm.editForm, { changeHandling: true, assigneeId: newAssignee, orderNo: '',
      responseDueAt: '2026-12-10T12:00:00+08:00', escalate: true, reason: '移交校内负责人复核' })
    await wrapper.vm.save()
    expect(api.updateSecondhandChannelComplaint).toHaveBeenCalledWith(entry.id, { expectedVersion: 1, localStatus: 'OPEN', orderNo: '',
      handling: { assigneeId: newAssignee, responseDueAt: '2026-12-10T12:00:00+08:00', escalate: true },
      reason: '移交校内负责人复核' })
    wrapper.unmount()
  })
  it('人工升级允许留空责任人，由后端按当前学校有效策略解析并复核资格', async () => {
    const assigned = { ...entry, version: 2, handling: { assigneeId: entry.createdBy,
      responseDueAt: '2026-12-10T04:00:00Z', overdue: true } }
    api.getSecondhandChannelComplaint.mockResolvedValue(assigned as never)
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(assigned as never)
    Object.assign(wrapper.vm.editForm, { changeHandling: true, assigneeId: '', responseDueAt: '2026-12-10T04:00:00Z',
      escalate: true, reason: '按默认升级策略转交处理' })
    await wrapper.vm.save()
    expect(api.updateSecondhandChannelComplaint).toHaveBeenCalledWith(entry.id, expect.objectContaining({
      handling: { assigneeId: null, responseDueAt: '2026-12-10T04:00:00Z', escalate: true },
    }))
    wrapper.unmount()
  })
  it('按本地状态与渠道筛选分页，不暴露学校入参', async () => {
    api.listSecondhandChannelComplaints.mockResolvedValue({ items: [entry], nextCursor: 'cursor-01', hasMore: true } as never)
    const wrapper = await mountPage()
    wrapper.vm.statusFilter = 'IN_PROGRESS'
    wrapper.vm.channelFilter = 'TIANQUE'
    await wrapper.vm.reload()
    expect(api.listSecondhandChannelComplaints).toHaveBeenLastCalledWith({ limit: 50, status: 'IN_PROGRESS', channel: 'TIANQUE' })
    expect(wrapper.vm.rows[0]?.merchantRef).toBe('merchant-A')
    api.listSecondhandChannelComplaints.mockResolvedValueOnce({ items: [{ ...entry, complaintRef: 'wechat-case-02' }],
      nextCursor: null, hasMore: false } as never)
    await wrapper.vm.loadMore()
    expect(api.listSecondhandChannelComplaints).toHaveBeenLastCalledWith({ cursor: 'cursor-01', limit: 50,
      status: 'IN_PROGRESS', channel: 'TIANQUE' })
    wrapper.unmount()
  })

  it('人工登记仅保存来源标识和操作理由，可保持未匹配和未核实', async () => {
    const wrapper = await mountPage()
    Object.assign(wrapper.vm.registerForm, {
      channel: 'WECHAT', merchantRef: 'merchant-A', complaintRef: 'wx-case-01', reason: '人工复核渠道投诉凭证',
    })
    wrapper.vm.registerForm.reason = '无效'
    await wrapper.vm.register()
    expect(api.registerSecondhandChannelComplaint).not.toHaveBeenCalled()
    wrapper.vm.registerForm.reason = '人工复核渠道投诉凭证'
    await wrapper.vm.register()
    expect(api.registerSecondhandChannelComplaint).toHaveBeenCalledWith({ channel: 'WECHAT', merchantRef: 'merchant-A',
      complaintRef: 'wx-case-01', reason: '人工复核渠道投诉凭证' })
    expect(api.listSecondhandChannelComplaints).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('逐笔更新学校订单匹配、本地流程和人工核实的渠道状态', async () => {
    const verified = { ...entry, linkedOrder: { id: '0197a000-0000-7000-8000-000000000003', orderNo: 'SH-1001' },
      channelObservation: { status: 'RECEIVED', sourceRef: 'wx-verify-01', verifiedAt: '2026-12-05T01:00:00Z',
        verifiedBy: entry.createdBy }, version: 2 }
    api.getSecondhandChannelComplaint.mockResolvedValueOnce(entry as never).mockResolvedValueOnce(verified as never)
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(entry as never)
    wrapper.vm.editForm.localStatus = 'IN_PROGRESS'
    wrapper.vm.editForm.orderNo = 'SH-1001'
    wrapper.vm.editForm.channelStatus = 'RECEIVED'
    wrapper.vm.editForm.sourceRef = 'wx-verify-01'
    wrapper.vm.editForm.reason = '渠道客服核实案件已受理'
    await wrapper.vm.save()

    expect(api.updateSecondhandChannelComplaint).toHaveBeenCalledWith(entry.id, {
      expectedVersion: 1, localStatus: 'IN_PROGRESS', orderNo: 'SH-1001',
      channelVerification: { status: 'RECEIVED', sourceRef: 'wx-verify-01' }, reason: '渠道客服核实案件已受理',
    })
    expect(wrapper.vm.detail?.version).toBe(2)
    wrapper.unmount()
  })

  it('详情关闭或过期可明确报错，状态冲突刷新原始记录后重试', async () => {
    const notFound = new (await import('@/v2/api/client')).V2ApiError({ code: 'RESOURCE_NOT_FOUND', number: 0,
      httpStatus: 404, message: 'complaint not found', traceId: '', retryable: false, details: {}, envelope: true })
    api.getSecondhandChannelComplaint.mockRejectedValueOnce(notFound).mockResolvedValueOnce(entry as never)
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(entry as never)
    await flushPromises()
    expect(wrapper.vm.detail).toBeUndefined()
    expect(wrapper.vm.detailError).toContain('complaint not found')
    await wrapper.vm.openDetail(entry as never)
    await flushPromises()
    const conflict = new (await import('@/v2/api/client')).V2ApiError({ code: 'OPTIMISTIC_LOCK_CONFLICT', number: 0,
      httpStatus: 409, message: 'stale', traceId: '', retryable: false, details: {}, envelope: true })
    api.updateSecondhandChannelComplaint.mockRejectedValueOnce(conflict)
    wrapper.vm.editForm.localStatus = 'CLOSED'
    wrapper.vm.editForm.reason = '解决渠道投诉后标记完成'
    await wrapper.vm.save()
    await flushPromises()
    expect(api.getSecondhandChannelComplaint).toHaveBeenCalledTimes(3)
    expect(ElMessageBox.alert).toHaveBeenCalled()
    wrapper.unmount()
  })
})
