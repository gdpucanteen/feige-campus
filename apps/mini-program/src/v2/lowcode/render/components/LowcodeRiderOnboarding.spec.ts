/**
 * 骑手入驻卡片用例：资格/档案/收益三段只读真实字段、枚举走词表、金额只按最小单位换算、
 * 点击只抛一个“去原生入驻页处理”动作；字段缺席不补假值，不显示 Invalid Date。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeRiderOnboarding from './LowcodeRiderOnboarding.vue'

const ready = {
  state: 'ACTIVE',
  online: true,
  serviceAreas: ['东区', '西区'],
  completedCount: 12,
  updatedAt: '2026-11-11T09:00:00+08:00',
  eligible: true,
  requiredDocuments: ['STUDENT_CARD', 'ID_CARD'],
  submittedDocuments: ['STUDENT_CARD'],
  evaluatedAt: '2026-11-10T18:00:00+08:00',
  today: { completedCount: 2, incomeMinor: 3000, currency: 'CNY' },
  week: { completedCount: 9, incomeMinor: 12600, currency: 'CNY' },
  month: { completedCount: 20, incomeMinor: 28000, currency: 'CNY' },
}

describe('LowcodeRiderOnboarding', () => {
  it('没有骑手档案时只显示空态，不渲染资格/收益假卡片', () => {
    const wrapper = mount(LowcodeRiderOnboarding, { props: { emptyText: '空' } })
    expect(wrapper.text()).toContain('空')
    expect(wrapper.find('.lowcode-rider-onboarding__card').exists()).toBe(false)
  })

  it('逐项渲染资格/档案/材料/收益，枚举不裸露、金额按分换算', () => {
    const wrapper = mount(LowcodeRiderOnboarding, { props: ready })
    const text = wrapper.find('.lowcode-rider-onboarding__card').text()
    expect(text).not.toContain('ACTIVE')
    expect(text).toContain('正常接单')
    expect(text).toContain('已具备接单资格')
    expect(text).toContain('东区、西区')
    expect(text).toContain('接单中')
    expect(text).toContain('12')
    expect(text).toContain('学生证')
    expect(text).toContain('身份证')
    expect(text).toContain('¥30.00')
    expect(text).toContain('¥126.00')
    expect(text).toContain('¥280.00')
    expect(text).not.toContain('STUDENT_CARD')
    expect(text).not.toContain('ID_CARD')
  })

  it('驳回态显示驳回原因，不显示“已具备资格”的正面结论', () => {
    const wrapper = mount(LowcodeRiderOnboarding, {
      props: { state: 'DENIED', eligible: false, deniedReason: '身份证反光', reasons: ['材料不清晰'] },
    })
    const text = wrapper.find('.lowcode-rider-onboarding__card').text()
    expect(text).toContain('入驻申请已被驳回')
    expect(text).toContain('身份证反光')
    expect(text).toContain('材料不清晰')
    expect(text).not.toContain('已具备接单资格')
  })

  it('驳回原因剥离内部枚举前缀，不把 RIDER_INACTIVE 直接印给用户', () => {
    const wrapper = mount(LowcodeRiderOnboarding, {
      props: {
        state: 'DENIED',
        eligible: false,
        deniedReason: 'RIDER_INACTIVE：尚无骑手档案，先在资质页提交材料',
        reasons: ['DOC_MISSING：学生证缺失'],
      },
    })
    const text = wrapper.find('.lowcode-rider-onboarding__card').text()
    expect(text).toContain('尚无骑手档案，先在资质页提交材料')
    expect(text).toContain('学生证缺失')
    expect(text).not.toContain('RIDER_INACTIVE')
    expect(text).not.toContain('DOC_MISSING')
  })

  it('点击只抛一个动作；未配 actionId 不抛、不显示入口', async () => {
    const withAction = mount(LowcodeRiderOnboarding, { props: { ...ready, actionId: 'open-onboarding-native' } })
    await withAction.find('.lowcode-rider-onboarding__card').trigger('tap')
    const events = withAction.emitted('action')
    expect(events).toHaveLength(1)
    expect(events![0][0]).toMatchObject({
      actionId: 'open-onboarding-native',
      event: 'tap',
      item: { state: 'ACTIVE', eligible: true },
    })

    const noAction = mount(LowcodeRiderOnboarding, { props: ready })
    await noAction.find('.lowcode-rider-onboarding__card').trigger('tap')
    expect(noAction.emitted('action')).toBeUndefined()
    expect(noAction.find('.lowcode-rider-onboarding__open').exists()).toBe(false)
  })

  it('字段缺席不补 0、未知状态原样保留、坏时间不显示 Invalid Date、标题命中词池', () => {
    const wrapper = mount(LowcodeRiderOnboarding, {
      props: {
        titleI18nKey: 'mini.lcTxt.rider-onboarding-page-title',
        state: 'MYSTERY_STATE',
        updatedAt: 'not-a-date',
        today: { completedCount: 0 },
      },
    })
    expect(wrapper.text()).not.toContain('¥0.00')
    expect(wrapper.text()).toContain('MYSTERY_STATE')
    expect(wrapper.text()).toContain('not-a-date')
    expect(wrapper.text()).not.toContain('Invalid Date')
    expect(wrapper.find('.lowcode-rider-onboarding__title').text()).not.toBe('mini.lcTxt.rider-onboarding-page-title')
  })
})
