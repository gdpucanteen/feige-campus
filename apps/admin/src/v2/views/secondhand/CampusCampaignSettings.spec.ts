import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import CampusCampaignSettings from './CampusCampaignSettings.vue'
import CampaignSubsidyPreview from './CampaignSubsidyPreview.vue'
import { createGlobalConfig } from '../../../test/mount-helper'
import type { SecondhandCampaignConfig } from '../../api/secondhandCampaigns'

const api = vi.hoisted(() => ({ preview: vi.fn() }))
vi.mock('@/v2/api/admin', async importOriginal => ({
  ...(await importOriginal<typeof import('@/v2/api/admin')>()),
  previewSecondhandChannelFee: api.preview,
}))

describe('CampusCampaignSettings subsidy controls', () => {
  it('previews the unsaved fee and subsidy and invalidates stale results when the input changes', async () => {
    let resolve!: (value: unknown) => void
    api.preview.mockReturnValueOnce(new Promise(settle => { resolve = settle }))
    const wrapper = mount(CampaignSubsidyPreview, {
      ...createGlobalConfig({ stubs: {
        ElInputNumber: defineComponent({
          template: '<input @input="$emit(\'update:modelValue\', Number($event.target.value))" />',
        }),
        ElAlert: defineComponent({ props: ['title'], template: '<div>{{ title }}</div>' }),
      } }),
      props: {
        campaignKey: 'dorm-sale',
        subsidy: { currency: 'CNY', enabled: true, totalBudgetMinor: 500, discountType: 'FIXED',
          discountValue: 12, perOrderCapMinor: 12, perBuyerCapMinor: 24 },
        feePolicy: { buyerServiceFeeBps: 100, sellerCommissionBps: 50, memberServiceFeeDiscountBps: 0,
          memberCommissionDiscountBps: 0, channelFeeRules: [
            { channel: 'WECHAT', enabled: false, rateBps: 25, fixedCostMinor: 10,
              feeBasis: 'PRE_CHANNEL_CHARGE', buyerShareBps: 0, sellerShareBps: 0,
              platformShareBps: 10000, minimumPlatformMarginMinor: 5 },
          ] },
      },
    })
    await wrapper.get('[data-test="open-subsidy-preview"]').trigger('click')
    await wrapper.get('[data-test="subsidy-preview-item"]').setValue('1000')
    await wrapper.get('[data-test="run-subsidy-preview"]').trigger('click')
    expect(api.preview).toHaveBeenCalledWith(expect.objectContaining({
      channel: 'WECHAT', itemAmountMinor: 1000,
      campaignSubsidy: { campaignKey: 'dorm-sale', rule: wrapper.props('subsidy') },
      feePolicy: wrapper.props('feePolicy'),
    }))
    await wrapper.get('[data-test="subsidy-preview-item"]').setValue('2000')
    resolve({ campaignSubsidy: { platformNetMinor: 10 } })
    await flushPromises()
    expect(wrapper.find('[data-test="subsidy-preview-result"]').exists()).toBe(false)
    api.preview.mockResolvedValueOnce({ campaignSubsidy: {
      currency: 'CNY', discountMinor: 12, buyerChargeMinor: 1988, sellerReceivesMinor: 2000,
      platformNetMinor: -12, minimumPlatformMarginMinor: 5, belowMinimumMargin: true,
      confirmedRevenueAvailableMinor: 20, confirmedRevenueShortfallMinor: 7, remainingBudgetMinor: 0,
      orderBudgetShortfallMinor: 2, committedBudgetShortfallMinor: 0,
    } })
    await wrapper.get('[data-test="run-subsidy-preview"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="subsidy-preview-result"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('低于平台毛利底线')
    expect(wrapper.text()).toContain('已确认收入不足')
    expect(wrapper.text()).toContain('本单预算不足')
    wrapper.unmount()
  })

  it('initializes legacy campaigns with a disabled CNY subsidy', () => {
    const campaigns: SecondhandCampaignConfig[] = [{
      key: 'dorm-sale',
      title: '毕业搬宿舍',
      position: 'MARKET_HOME' as const,
      enabled: true,
      categoryCodes: [],
      itemKind: 'ALL' as const,
      listingIds: [],
      startsAt: '2026-12-05T12:00:00Z',
      endsAt: '2026-12-05T23:00:00Z',
    }]
    const wrapper = mount(CampusCampaignSettings, {
      ...createGlobalConfig(),
      props: { modelValue: campaigns, categories: [], disabled: false },
    })

    expect(campaigns[0].subsidy).toEqual({
      currency: 'CNY',
      enabled: false,
      totalBudgetMinor: 0,
      discountType: 'FIXED',
      discountValue: 0,
      perOrderCapMinor: 0,
      perBuyerCapMinor: 0,
    })
    expect(wrapper.find('[data-test="subsidy-budget-summary"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('shows all campaign budget and settlement balances to operators', () => {
    const wrapper = mount(CampusCampaignSettings, {
      ...createGlobalConfig(),
      props: {
        modelValue: [{
          key: 'dorm-sale',
          title: '毕业搬宿舍',
          position: 'MARKET_HOME',
          enabled: true,
          categoryCodes: [],
          itemKind: 'ALL',
          listingIds: [],
          startsAt: '2026-12-05T12:00:00Z',
          endsAt: '2026-12-05T23:00:00Z',
          subsidy: {
            currency: 'CNY',
            enabled: true,
            totalBudgetMinor: 50000,
            discountType: 'FIXED',
            discountValue: 300,
            perOrderCapMinor: 300,
            perBuyerCapMinor: 1000,
          },
        }],
        categories: [],
        disabled: false,
        budgetSummaries: [{
          campaignKey: 'dorm-sale',
          currency: 'CNY',
          allocatedMinor: 50000,
          availableMinor: 42000,
          reservedMinor: 3000,
          redeemedMinor: 3000,
          disbursedMinor: 1000,
          pendingRestorationMinor: 1000,
        }],
      },
    })

    const summary = wrapper.get('[data-test="subsidy-budget-summary"]')
    expect(summary.text()).toContain('已拨总额 50000 分')
    expect(summary.text()).toContain('可用预算 42000 分')
    expect(summary.text()).toContain('预占 3000 分')
    expect(summary.text()).toContain('未结算核销 3000 分')
    expect(summary.text()).toContain('已结算拨出 1000 分')
    expect(summary.text()).toContain('待拨恢复 1000 分')
    wrapper.unmount()
  })
})
