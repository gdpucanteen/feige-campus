/**
 * 钱包账本行用例：金额分单位、收入/支出方向、变动后余额、分类枚举译文与缺键原样保留。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeWalletLedger from './LowcodeWalletLedger.vue'

const items = [
  { entryId: 'e1', category: 'TOP_UP', direction: 'IN', amountMinor: 1200, currency: 'CNY', balanceAfterMinor: 10000, occurredAt: '2026-11-11T00:00:00Z' },
  { entryId: 'e2', category: 'PAYMENT', direction: 'OUT', amountMinor: 500, currency: 'CNY', balanceAfterMinor: 9500, occurredAt: 'not-a-time' },
  { entryId: 'e3', category: 'MYSTERY', direction: 'IN', amountMinor: 1, currency: 'USD', balanceAfterMinor: 0 },
]

describe('LowcodeWalletLedger', () => {
  it('渲染方向、分单位金额与变动后余额，分类命中译文', () => {
    const wrapper = mount(LowcodeWalletLedger, { props: { items } })
    const amounts = wrapper.findAll('.lowcode-wallet-ledger__amount')
    expect(amounts[0].text()).toBe('+¥12.00')
    expect(amounts[1].text()).toBe('-¥5.00')
    // 币种不是 CNY 时不冒充人民币符号
    expect(amounts[2].text()).toBe('+USD 0.01')
    expect(wrapper.text()).toContain('余额 ¥100.00')
    expect(wrapper.text()).toContain('余额 ¥95.00')
    expect(wrapper.findAll('.lowcode-wallet-ledger__category')[0].text()).toBe('充值')
    expect(wrapper.findAll('.lowcode-wallet-ledger__category')[1].text()).toBe('支付')
    // 契约新增枚举但语言包未跟上时，宁可露出原枚举也不静默变空
    expect(wrapper.findAll('.lowcode-wallet-ledger__category')[2].text()).toBe('MYSTERY')
    // 时区由运行环境决定，只钉住"已格式化且没丢日期"，不把一个时区写进契约
    expect(wrapper.findAll('.lowcode-wallet-ledger__when')[0].text()).toMatch(/^2026-11-1[01] /)
    expect(wrapper.findAll('.lowcode-wallet-ledger__when')[1].text()).toBe('not-a-time')
  })

  it('账户头部显示可用/冻结余额，分单位与币种同账本口径', () => {
    const wrapper = mount(LowcodeWalletLedger, {
      props: { account: { currency: 'CNY', availableAmountMinor: 10000, frozenAmountMinor: 500 } },
    })
    expect(wrapper.text()).toContain('可用余额')
    expect(wrapper.text()).toContain('冻结中')
    expect(wrapper.findAll('.lowcode-wallet-ledger__account-value').map((node) => node.text())).toEqual(['¥100.00', '¥5.00'])

    const hidden = mount(LowcodeWalletLedger, {
      props: { account: { availableAmountMinor: 10000 }, showAccount: false },
    })
    expect(hidden.find('.lowcode-wallet-ledger__account').exists()).toBe(false)
  })

  it('三个余额字段分别绑定（模板数据源形态）：0 也要出头部，非 CNY 保留币种', () => {
    const wrapper = mount(LowcodeWalletLedger, {
      props: { currency: 'USD', availableAmountMinor: 1000, frozenAmountMinor: 0 },
    })
    expect(wrapper.text()).toContain('可用余额')
    expect(wrapper.findAll('.lowcode-wallet-ledger__account-value').map((node) => node.text())).toEqual(['USD 10.00', 'USD 0.00'])
  })

  it('空态走默认文案；可关闭余额行与自定义标题/空态', () => {
    const empty = mount(LowcodeWalletLedger)
    expect(empty.find('.lowcode-wallet-ledger__empty').text()).toBe('暂无账单')

    const custom = mount(LowcodeWalletLedger, { props: { items: [], title: '收支明细', emptyText: '还没有记录' } })
    expect(custom.find('.lowcode-wallet-ledger__title').text()).toBe('收支明细')
    expect(custom.find('.lowcode-wallet-ledger__empty').text()).toBe('还没有记录')

    const noBalance = mount(LowcodeWalletLedger, { props: { items: items.slice(0, 1), showBalance: false } })
    expect(noBalance.find('.lowcode-wallet-ledger__balance').exists()).toBe(false)
  })

  it('金额缺失或非数字不伪造 0，只保留分类与时间', () => {
    const missing = mount(LowcodeWalletLedger, { props: { items: [{ entryId: 'e4', category: 'REFUND', direction: 'IN' }] } })
    expect(missing.find('.lowcode-wallet-ledger__amount').text()).toBe('')
    expect(missing.find('.lowcode-wallet-ledger__balance').exists()).toBe(false)
  })
})
