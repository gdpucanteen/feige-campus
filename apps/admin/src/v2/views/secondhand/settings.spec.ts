import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import Settings from './settings.vue'

// 页面模板文本已接 vue-i18n（admin.v2.secondhand.settings.*）；按全仓惯例 mock 成恒等 t()
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessageBox: { alert: vi.fn(), confirm: vi.fn() } }
})

vi.mock('../../api/admin', () => ({
  getSecondhandGlobalSettings: vi.fn(),
  updateSecondhandGlobalSettings: vi.fn(),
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
  })

  it('IM 留存策略固定为 90 天自动销毁且不允许通过表单改写', async () => {
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-sh-settings__im-policy').exists()).toBe(true)
    // 模板文本已本地化（t() 恒等 mock 回键名），断言按键名钉住三枚固定策略标签
    expect(wrapper.find('.v2-sh-settings__im-policy').text()).toContain('admin.v2.secondhand.settings.imRetain')
    expect(wrapper.find('.v2-sh-settings__im-policy').text()).toContain('admin.v2.secondhand.settings.imAutoDestroy')
    expect(wrapper.find('.v2-sh-settings__im-policy').text()).toContain('admin.v2.secondhand.settings.imNoExport')

    wrapper.vm.form.retentionDays = 30
    wrapper.vm.form.destroyEnabled = false
    wrapper.vm.reason = '验证固定 IM 策略'
    const { ElMessageBox } = await import('element-plus')
    vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
    mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({ ...settingsView, version: 3 } as never)
    await wrapper.vm.save()

    expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(
      expect.objectContaining({ imRetention: { retentionDays: 90, destroyEnabled: true } }),
    )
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
})
