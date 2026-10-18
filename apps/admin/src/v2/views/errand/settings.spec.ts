import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import Settings from './settings.vue'

vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessageBox: { alert: vi.fn(), confirm: vi.fn() } }
})

// 页面模板文本已接 vue-i18n（admin.v2.errand.settings.*）；按全仓惯例 mock 成恒等 t()
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

vi.mock('../../api/admin', () => ({
  getErrandConfig: vi.fn(),
  createErrandConfigDraft: vi.fn(),
  publishErrandConfig: vi.fn(),
  rollbackErrandConfig: vi.fn(),
  resetErrandReceiptCode: vi.fn(),
  viewAdminErrandContact: vi.fn(),
}))

const mockAdminApi = vi.mocked(await import('../../api/admin'), true)

const publishedView = {
  id: '018f0000-0000-7000-8000-0000000000a1',
  version: 2,
  status: 'PUBLISHED' as const,
  payload: {
    pickupEvidenceReq: 'REQUIRED' as const, pickupEvidenceMin: 1, pickupEvidenceMax: 3,
    deliveryEvidenceReq: 'REQUIRED' as const, deliveryEvidenceMin: 1, deliveryEvidenceMax: 3,
    phoneVisibleMinutes: 30, autoCompleteHours: 48, receiptCodeMaxAttempts: 5,
    evidenceRetentionDays: 180, postSaleWindowDays: 7, riskExempt: false,
  },
  changeReason: 'v2 发布', createdBy: '018f0000-0000-7000-8000-0000000000b1',
  approvedBy: '018f0000-0000-7000-8000-0000000000b2', checksum: 'ab'.repeat(32),
  createdAt: '2026-09-29T08:00:00Z', publishedAt: '2026-09-29T09:00:00Z',
}

function board(overrides: Partial<Record<'published' | 'drafts' | 'history', unknown>> = {}) {
  return {
    published: overrides.published === undefined ? publishedView : overrides.published,
    drafts: (overrides.drafts as unknown[]) ?? [],
    history: (overrides.history as unknown[]) ?? [publishedView],
  }
}

async function mountPage() {
  const wrapper = mount(Settings, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.getErrandConfig.mockResolvedValue(board() as never)
})

describe('跑腿配置中心（V2）', () => {
  it('首屏读取看板：发布/草稿/历史三段就位', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.published?.version).toBe(2)
    expect(wrapper.vm.drafts).toEqual([])
    expect(wrapper.vm.history).toHaveLength(1)
  })

  it('无发布版本时 published 为空（新订单走内置缺省，页面如实呈现）', async () => {
    mockAdminApi.getErrandConfig.mockResolvedValue(board({ published: null }) as never)
    const empty = await mountPage()
    expect(empty.vm.phase).toBe('ready')
    expect(empty.vm.published).toBeNull()
    expect(empty.vm.history).toHaveLength(1)
  })

  it('加载失败进错误相位并可重试；不伪装成功', async () => {
    mockAdminApi.getErrandConfig.mockRejectedValue(new Error('网络断开'))
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.vm.errorText).toContain('网络断开')
    mockAdminApi.getErrandConfig.mockResolvedValue(board() as never)
    await wrapper.vm.reload()
    expect(wrapper.vm.phase).toBe('ready')
  })

  it('新建草稿：理由过短不发请求；成功后重载看板', async () => {
    const wrapper = await mountPage()
    wrapper.vm.draftForm.changeReason = 'x'
    await wrapper.vm.submitDraft()
    expect(mockAdminApi.createErrandConfigDraft).not.toHaveBeenCalled()

    wrapper.vm.draftForm.changeReason = '调整自动完结为 24 小时'
    mockAdminApi.createErrandConfigDraft.mockResolvedValue(publishedView as never)
    await wrapper.vm.submitDraft()
    expect(mockAdminApi.createErrandConfigDraft).toHaveBeenCalledWith(
      expect.objectContaining({ autoCompleteHours: 48, changeReason: '调整自动完结为 24 小时' }),
    )
  })

  it('新建草稿：依赖违规 422 的服务端 message 原样展示，不吞错误', async () => {
    const wrapper = await mountPage()
    wrapper.vm.draftForm.changeReason = 'DISABLED 还要 1 张（必然被拒）'
    mockAdminApi.createErrandConfigDraft.mockRejectedValue(new Error('证据不符合订单策略要求'))
    await wrapper.vm.submitDraft()
    expect(vi.mocked((await import('element-plus')).ElMessageBox).alert).toHaveBeenCalledWith(
      expect.stringContaining('证据不符合订单策略要求'),
      expect.anything(),
    )
  })

  it('发布：带审批单按契约 body 提交并重载；回滚 = 以历史版本发布新版本', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openPublish(wrapper.vm.drafts[0] ?? publishedView)
    expect(wrapper.vm.approvalOpen).toBe(true)

    wrapper.vm.approvalIdInput = ''
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.publishErrandConfig).not.toHaveBeenCalled()

    wrapper.vm.approvalIdInput = '018f0000-0000-7000-8000-0000000000c1'
    mockAdminApi.publishErrandConfig.mockResolvedValue(publishedView as never)
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.publishErrandConfig).toHaveBeenCalledWith(
      publishedView.id, { approvalId: '018f0000-0000-7000-8000-0000000000c1' },
    )

    wrapper.vm.openRollback(publishedView)
    // 打开回滚对话框会清空上次的审批单输入：重填后再提交（真实流程同样如此）
    wrapper.vm.approvalIdInput = '018f0000-0000-7000-8000-0000000000c1'
    mockAdminApi.rollbackErrandConfig.mockResolvedValue(publishedView as never)
    await wrapper.vm.submitApproval()
    expect(mockAdminApi.rollbackErrandConfig).toHaveBeenCalledWith(
      expect.objectContaining({ toVersion: 2, approvalId: '018f0000-0000-7000-8000-0000000000c1' }),
    )
  })
})
