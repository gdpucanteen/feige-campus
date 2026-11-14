/**
 * 邀请阶梯用例：邀请码对象解包、统计数字、阶梯达成/差额、无数据空态。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeInviteTier from './LowcodeInviteTier.vue'

const summary = {
  code: { code: 'FEIGE2026', state: 'ACTIVE', maxUses: 10, usedCount: 3 },
  invitedCount: 3,
  pointsEarned: 30,
  tiers: [
    { tier: 'T1', threshold: 2, bonusPoints: 10, achieved: true },
    { tier: 'T2', threshold: 5, bonusPoints: 30, achieved: false },
  ],
}

describe('LowcodeInviteTier', () => {
  it('邀请码从 code 对象解包，统计与阶梯按真实字段渲染', () => {
    const wrapper = mount(LowcodeInviteTier, { props: { summary, title: '邀请同学' } })
    expect(wrapper.text()).toContain('邀请同学')
    expect(wrapper.text()).toContain('FEIGE2026')
    expect(wrapper.text()).toContain('已邀请同学')
    expect(wrapper.text()).toContain('累计邀请积分')
    expect(wrapper.findAll('.lowcode-invite-tier__stat-value').map((node) => node.text())).toEqual(['3', '30'])
    expect(wrapper.text()).toContain('邀请满 2 人')
    expect(wrapper.text()).toContain('+10 积分')
    expect(wrapper.text()).toContain('已达成')
    expect(wrapper.text()).toContain('还差 2 人')
    expect(wrapper.text()).toContain('+30 积分')
  })

  it('四个字段分别绑定（模板数据源形态）：code 对象、统计与 tiers 独立传入', () => {
    const wrapper = mount(LowcodeInviteTier, {
      props: {
        code: { code: 'FEIGE2026', state: 'ACTIVE' },
        invitedCount: 1,
        pointsEarned: 5,
        tiers: [{ tier: 'T1', threshold: 2, bonusPoints: 10, achieved: false }],
      },
    })
    expect(wrapper.text()).toContain('FEIGE2026')
    expect(wrapper.findAll('.lowcode-invite-tier__stat-value').map((node) => node.text())).toEqual(['1', '5'])
    expect(wrapper.text()).toContain('还差 1 人')
  })

  it('无邀请码时显示生成引导，不把 code 对象渲染成 [object Object]', () => {
    const noCode = mount(LowcodeInviteTier, {
      props: { summary: { code: null, invitedCount: 0, pointsEarned: 0, tiers: [] } },
    })
    expect(noCode.text()).toContain('还没有邀请码')
    expect(noCode.text()).not.toContain('[object Object]')
  })

  it('无汇总数据走空态；可只显示统计不显示阶梯', () => {
    const empty = mount(LowcodeInviteTier)
    expect(empty.find('.lowcode-invite-tier__empty').text()).toBe('邀请信息加载失败')

    const statsOnly = mount(LowcodeInviteTier, { props: { summary, showTiers: false } })
    expect(statsOnly.text()).toContain('已邀请同学')
    expect(statsOnly.text()).not.toContain('邀请阶梯奖励')
  })
})
