import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import Settings from './settings.vue'


vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessageBox: { alert: vi.fn(), confirm: vi.fn() } }
})

vi.mock('../../api/admin', () => ({
  getSecondhandGlobalSettings: vi.fn(),
  updateSecondhandGlobalSettings: vi.fn(),
  // V173 售后冻结：页面 reload 会顺带读一次 → 仍走真实的 saveHold 路径
  getSecondhandPayoutHoldSettings: vi.fn(),
  updateSecondhandPayoutHoldSettings: vi.fn(),
  // V182 议价时限：页面 reload 会顺带读一次 → 仍走真实的 saveTiming 路径
  getSecondhandTradeTiming: vi.fn(),
  updateSecondhandTradeTiming: vi.fn(),
  // V183 交易节点时限：同上，走真实的 saveNodes 路径
  getSecondhandTradeNodes: vi.fn(),
  updateSecondhandTradeNodes: vi.fn(),
}))

const mockAdminApi = vi.mocked(await import('../../api/admin'), true)

const settingsView = {
  version: 2,
  updatedAt: '2026-09-30T03:00:00Z',
  quota: { freeListingQuota: 4, freeUnlimited: false, membershipTriggerEnabled: true },
  membership: {
    plans: [
      { planCode: 'MONTHLY', enabled: true, priceAmountMinor: 800, currency: 'CNY', bonusQuota: 10,
        durationDays: 30 },
    ],
  },
  graduationSeason: {
    enabled: false, quota: 20, unlimited: false, title: '毕业季清仓', announcement: '公告',
  },
  imRetention: { retentionDays: 90, destroyEnabled: true },
  moderation: { reviewEnabled: false },
  expiryHandling: { overQuotaStrategy: 'KEEP_ALL', keepRecentN: 0 },
  feePolicy: { buyerServiceFeeBps: 250, sellerCommissionBps: 500, memberServiceFeeDiscountBps: 10000, memberCommissionDiscountBps: 2500 },
  notificationTemplates: [],
}

async function mountPage() {
  const wrapper = mount(Settings, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.getSecondhandGlobalSettings.mockResolvedValue(settingsView as never)
  // 默认口径：未配置 → 显示代码默认 1 天（与服务端 configured=false 一致）
  mockAdminApi.getSecondhandPayoutHoldSettings.mockResolvedValue(
    { holdDays: 1, configured: false } as never)
  // V182 默认口径：未配置 → 显示代码默认 24 小时 / 2 小时（与服务端 configured=false 一致）
  mockAdminApi.getSecondhandTradeTiming.mockResolvedValue(
    { offerTtlHours: 24, acceptedTtlHours: 2, configured: false } as never)
  // V183 默认口径：未配置 → 显示代码默认 7 天 / 48 小时（与服务端 configured=false 一致）
  mockAdminApi.getSecondhandTradeNodes.mockResolvedValue(
    { autoReleaseGraceDays: 7, evidenceHours: 48, configured: false } as never)
})

describe('二手闲置全局设置（V2）', () => {
  it('首屏读取当前版本：四组配置 + 审核组就位', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.version).toBe(2)
    expect(wrapper.vm.form.freeListingQuota).toBe(4)
    expect(wrapper.vm.form.reviewEnabled).toBe(false)
    expect(wrapper.vm.form.plans).toHaveLength(1)
    expect(wrapper.vm.form.retentionDays).toBe(90)
    expect(wrapper.vm.form.feePolicy).toEqual(settingsView.feePolicy)
    // V173：售后冻结天数同屏读入，未配置时显示默认 1 天
    expect(wrapper.vm.holdDays).toBe(1)
    expect(wrapper.vm.holdConfigured).toBe(false)
    // V182：议价时限同屏读入，未配置时显示默认 24/2 小时
    expect(wrapper.vm.offerTtlHours).toBe(24)
    expect(wrapper.vm.acceptedTtlHours).toBe(2)
    expect(wrapper.vm.timingConfigured).toBe(false)
    // V183：交易节点时限同屏读入，未配置时显示默认 7 天 / 48 小时
    expect(wrapper.vm.autoReleaseGraceDays).toBe(7)
    expect(wrapper.vm.evidenceHours).toBe(48)
    expect(wrapper.vm.nodeConfigured).toBe(false)
  })

  it('IM 留存天数与销毁开关可自定义：表单值原样上送（不再被 90/true 覆盖）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-sh-settings__im-policy').exists()).toBe(true)
    expect(wrapper.find('.v2-sh-settings__days').exists()).toBe(true)
    expect(wrapper.find('.v2-sh-settings__im-policy').text()).toContain('不支持导出')

    wrapper.vm.form.retentionDays = 30
    wrapper.vm.form.destroyEnabled = false
    expect(wrapper.find('.el-alert').exists()).toBe(true)
    wrapper.vm.reason = '把 IM 保留期改为 30 天并关闭自动销毁'
    const { ElMessageBox } = await import('element-plus')
    vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
    mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({ ...settingsView, version: 3 } as never)
    await wrapper.vm.save()

    expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(
      expect.objectContaining({ imRetention: { retentionDays: 30, destroyEnabled: false } }),
    )
  })

  it('IM 留存天数越界：本地拦截、不发请求', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    wrapper.vm.form.retentionDays = 0
    wrapper.vm.reason = '把 IM 保留期改为 0 天'
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()
    expect(vi.mocked(ElMessageBox.alert)).toHaveBeenCalled()
  })
  it('通知模板键只能从真实发送清单里选：默认落在第一个未用键，重复键在下拉里置灰', async () => {
    const wrapper = await mountPage()
    wrapper.vm.addTemplate()
    expect(wrapper.vm.form.templates[0].templateKey).toBe('secondhand.order.created')
    expect(wrapper.vm.templateKeyTaken('secondhand.order.created', 0)).toBe(false)

    wrapper.vm.addTemplate()
    expect(wrapper.vm.form.templates[1].templateKey).toBe('secondhand.order.paid')
    expect(wrapper.vm.templateKeyTaken('secondhand.order.created', 1)).toBe(true)
    expect(wrapper.vm.templateKeyTaken('secondhand.order.created', 0)).toBe(false)
  })

  it('未知模板键：本地拦截并说明原因，不发请求（避免"存了但永远不生效"）', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    wrapper.vm.form.templates = [{ templateKey: 'secondhand.order.paid2', title: '买家已付款', body: '' }]
    wrapper.vm.reason = '修正模板键为真实键'
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()
    expect(vi.mocked(ElMessageBox.alert)).toHaveBeenCalled()
    expect(wrapper.vm.reason).toBe('修正模板键为真实键')
  })

  it('加载失败进错误相位并可重试；不伪装成功', async () => {
    mockAdminApi.getSecondhandGlobalSettings.mockRejectedValueOnce(new Error('设置读取失败'))
    const failed = await mountPage()
    expect(failed.vm.phase).toBe('error')
    expect(failed.vm.errorText).toContain('设置读取失败')

    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
  })

  it('保存：理由不足拦截；成功后版本推进并清空理由', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()

    wrapper.vm.reason = 'abc'
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()

    wrapper.vm.reason = '毕业季前将免费额度调整为 6 件'
    vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
    mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({
      ...settingsView, version: 3,
    } as never)
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(
      expect.objectContaining({
        expectedVersion: 2,
        moderation: { reviewEnabled: false },
        expiryHandling: { overQuotaStrategy: 'KEEP_ALL', keepRecentN: 0 },
        feePolicy: settingsView.feePolicy,
        notificationTemplates: [],
      }),
    )
    expect(wrapper.vm.version).toBe(3)
    expect(wrapper.vm.reason).toBe('')
  })

  it('保存：确认框取消时静默返回——不发请求、不留未处理拒绝、理由不清空', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()

    wrapper.vm.reason = '毕业季前将免费额度调整为 6 件'
    // 真实 ElMessageBox 取消时以 'cancel' reject；裸 await 会让它变成未处理的 Promise 拒绝
    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel')
    await wrapper.vm.save()

    expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()
    // 未成功：理由不清空（一次性输入只在成功后清，与全仓约定一致）
    expect(wrapper.vm.reason).toBe('毕业季前将免费额度调整为 6 件')
  })

  it('售后冻结天数：改 0 也发得出去（0 = 关闭冻结，服务端按 0 保存）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.updateSecondhandPayoutHoldSettings.mockResolvedValue(
      { holdDays: 0, configured: true } as never)
    wrapper.vm.holdDays = 0
    wrapper.vm.holdReason = '先关闭冻结，观察一周争议量'
    await wrapper.vm.saveHold()
    expect(mockAdminApi.updateSecondhandPayoutHoldSettings).toHaveBeenCalledWith(
      { holdDays: 0, reason: '先关闭冻结，观察一周争议量' })
    expect(wrapper.vm.holdConfigured).toBe(true)
    expect(wrapper.vm.holdReason).toBe('')
  })

  it('议价时限：改 48/6 小时保存成功，回填与 configured 一并更新', async () => {
    const wrapper = await mountPage()
    mockAdminApi.updateSecondhandTradeTiming.mockResolvedValue(
      { offerTtlHours: 48, acceptedTtlHours: 6, configured: true } as never)
    wrapper.vm.offerTtlHours = 48
    wrapper.vm.acceptedTtlHours = 6
    wrapper.vm.timingReason = '毕业季议价节奏放慢'
    await wrapper.vm.saveTiming()
    expect(mockAdminApi.updateSecondhandTradeTiming).toHaveBeenCalledWith(
      { offerTtlHours: 48, acceptedTtlHours: 6, reason: '毕业季议价节奏放慢' })
    expect(wrapper.vm.timingConfigured).toBe(true)
    expect(wrapper.vm.timingReason).toBe('')
  })

  it('议价时限越界：73 小时本地拦截、不发请求', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    wrapper.vm.offerTtlHours = 73
    wrapper.vm.timingReason = '测试越界拦截'
    await wrapper.vm.saveTiming()
    expect(mockAdminApi.updateSecondhandTradeTiming).not.toHaveBeenCalled()
    expect(vi.mocked(ElMessageBox.alert)).toHaveBeenCalled()
  })

  it('议价时限理由不足：本地拦截、不发请求', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    wrapper.vm.timingReason = 'abc'
    await wrapper.vm.saveTiming()
    expect(mockAdminApi.updateSecondhandTradeTiming).not.toHaveBeenCalled()
    expect(vi.mocked(ElMessageBox.alert)).toHaveBeenCalled()
  })

  it('售后冻结读取失败：卡内告警，不再伪装成"当前为系统默认"', async () => {
    mockAdminApi.getSecondhandPayoutHoldSettings.mockRejectedValueOnce(new Error('库连接超时'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.holdLoadFailed).toBe(true)
    expect(wrapper.findAll('.v2-sh-settings__load-warning')).toHaveLength(1)
  })

  it('议价时限读取失败：卡内告警，不再挂"默认配置"标签', async () => {
    mockAdminApi.getSecondhandTradeTiming.mockRejectedValueOnce(new Error('库连接超时'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.timingLoadFailed).toBe(true)
    expect(wrapper.findAll('.v2-sh-settings__load-warning')).toHaveLength(1)
  })

  it('交易节点时限可自定义：表单值原样上送，保存后标已配置并清空理由', async () => {
    const wrapper = await mountPage()
    mockAdminApi.updateSecondhandTradeNodes.mockResolvedValue(
      { autoReleaseGraceDays: 15, evidenceHours: 72, configured: true } as never)
    wrapper.vm.autoReleaseGraceDays = 15
    wrapper.vm.evidenceHours = 72
    wrapper.vm.nodeReason = '结算故障兜底期延长'
    await wrapper.vm.saveNodes()
    expect(mockAdminApi.updateSecondhandTradeNodes).toHaveBeenCalledWith(
      { autoReleaseGraceDays: 15, evidenceHours: 72, reason: '结算故障兜底期延长' })
    expect(wrapper.vm.nodeConfigured).toBe(true)
    expect(wrapper.vm.nodeReason).toBe('')
  })

  it('交易节点时限越界：31 天本地拦截、不发请求', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    wrapper.vm.autoReleaseGraceDays = 31
    wrapper.vm.nodeReason = '测试越界拦截'
    await wrapper.vm.saveNodes()
    expect(mockAdminApi.updateSecondhandTradeNodes).not.toHaveBeenCalled()
    expect(vi.mocked(ElMessageBox.alert)).toHaveBeenCalled()
  })

  it('交易节点时限读取失败：卡内告警，不再挂"默认配置"标签', async () => {
    mockAdminApi.getSecondhandTradeNodes.mockRejectedValueOnce(new Error('库连接超时'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.nodeLoadFailed).toBe(true)
    expect(wrapper.findAll('.v2-sh-settings__load-warning')).toHaveLength(1)
  })

})
