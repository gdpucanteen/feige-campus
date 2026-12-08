import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import CampusCampaignSettings from './CampusCampaignSettings.vue'
import { createGlobalConfig } from '../../../test/mount-helper'
import type { SecondhandCampaignConfig } from '../../api/secondhandCampaigns'

describe('CampusCampaignSettings subsidy controls', () => {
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
