/**
 * V2 支付/退款详情（2026-11-12 覆盖率补强：此前该页零用例）。
 *
 * 关心的是"能不能退、退多少、错了说什么"这三件事：
 *  - 只有钱包充值（非担保型）+ 仍有可退余额才给退款表单；二手/跑腿等担保资金不给必败按钮；
 *  - 金额/原因三条校验各自有独立文案，校验不过不发请求；
 *  - 已有退款单时展示退款进度并可刷新；刷新失败如实报错。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const hoisted = vi.hoisted(() => ({
  params: { id: 'pay-1' } as Record<string, string>,
  taro: {
    navigateTo: vi.fn(() => Promise.resolve()),
    navigateBack: vi.fn(() => Promise.resolve()),
    getStorageSync: vi.fn(() => ''),
    setStorageSync: vi.fn(),
    getSystemInfoSync: vi.fn(() => ({ language: 'zh-CN' })),
    getCurrentInstance: vi.fn(() => ({ router: { params: hoisted.params } })),
  },
  money: {
    getPayment: vi.fn(),
    getLatestRefund: vi.fn(),
    getRefund: vi.fn(),
    refundPayment: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({
  default: hoisted.taro,
  getCurrentInstance: hoisted.taro.getCurrentInstance,
}))
vi.mock('../../services/api/money', () => hoisted.money)

function payment(overrides: Record<string, unknown> = {}) {
  return {
    id: 'pay-1',
    bizType: 'WALLET_TOP_UP',
    status: 'SUCCEEDED',
    channel: 'WECHAT',
    amountMinor: 1000,
    paidAmountMinor: 1000,
    currency: 'CNY',
    createdAt: '2026-11-01T02:03:00',
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  hoisted.params = { id: 'pay-1' }
  hoisted.money.getPayment.mockResolvedValue(payment())
  hoisted.money.getLatestRefund.mockResolvedValue(null)
  hoisted.money.getRefund.mockResolvedValue({ id: 'r-1', refundAmountMinor: 1000, currency: 'CNY', status: 'PROCESSING', createdAt: '2026-11-02T02:03:00' })
})

describe('v2 支付/退款详情', () => {
  it('冷启动恢复已有退款：支付详情成功后查询最新退款，不依赖内存中的 ref', async () => {
    hoisted.money.getLatestRefund.mockResolvedValue({ id: 'r-existing', refundAmountMinor: 500, currency: 'CNY', status: 'PROCESSING', createdAt: '2026-11-02T02:03:00' })
    const wrapper = await mountPage()
    expect(hoisted.money.getLatestRefund).toHaveBeenCalledWith('pay-1')
    expect(wrapper.text()).toContain('退款单')
    expect(wrapper.find('.v2-pay-detail__secondary').exists()).toBe(true)
    expect(wrapper.find('.v2-pay-detail__primary').exists()).toBe(false)
  })

  it('最新退款查询失败：支付详情仍可用，并明确显示查询失败', async () => {
    hoisted.money.getLatestRefund.mockRejectedValue(new Error('退款查询超时'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('¥10.00')
    expect(wrapper.text()).toContain('退款状态刷新失败')
    expect(wrapper.find('.v2-pay-detail__primary').exists()).toBe(true)
  })

  it('钱包充值已支付：展示金额与字段，并给退款表单且默认填可退余额', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('¥10.00')
    expect(wrapper.text()).toContain('已支付')
    expect(wrapper.find('.v2-pay-detail__primary').exists()).toBe(true)
    expect((wrapper.find('.v2-pay-detail__input').element as HTMLInputElement).value).toBe('10.00')
  })

  it('担保型资金（跑腿）：不给退款表单，改为引导去对应订单页', async () => {
    hoisted.money.getPayment.mockResolvedValue(payment({ bizType: 'ERRAND' }))
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-pay-detail__primary').exists()).toBe(false)
    expect(wrapper.text()).toContain('担保交易请回对应订单页处理')
  })

  it('已全额退完：无可退余额 → 不给表单', async () => {
    hoisted.money.getPayment.mockResolvedValue(payment({ status: 'REFUNDED', refundedAmountMinor: 1000 }))
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-pay-detail__primary').exists()).toBe(false)
  })

  it('缺 id：错误态并明说"缺参数"，不伪装成加载失败', async () => {
    hoisted.params = {}
    const wrapper = await mountPage()
    expect(hoisted.money.getPayment).not.toHaveBeenCalled()
    expect(wrapper.find('.feige-phase--error').exists()).toBe(true)
  })

  it('金额校验：非数字与超额各自报错，都不发请求', async () => {
    const wrapper = await mountPage()
    const input = wrapper.find('.v2-pay-detail__input')
    await input.setValue('abc')
    await wrapper.find('.v2-pay-detail__primary').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('请输入正确的退款金额')
    await input.setValue('999')
    await wrapper.find('.v2-pay-detail__primary').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('退款金额不能超过剩余可退金额')
    expect(hoisted.money.refundPayment).not.toHaveBeenCalled()
  })

  it('原因过短：报错不发请求', async () => {
    const wrapper = await mountPage()
    const inputs = wrapper.findAll('.v2-pay-detail__input')
    await inputs[0]!.setValue('5')
    await inputs[1]!.setValue('x')
    await wrapper.find('.v2-pay-detail__primary').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('退款原因需 2–500 字')
    expect(hoisted.money.refundPayment).not.toHaveBeenCalled()
  })

  it('提交成功：按分单位与币种发起，随后重载详情并出现退款单卡片', async () => {
    const accepted = { id: 'r-9', refundAmountMinor: 500, currency: 'CNY', status: 'REQUESTED', createdAt: '2026-11-02T00:00:00' }
    hoisted.money.refundPayment.mockResolvedValue(accepted)
    hoisted.money.getLatestRefund.mockResolvedValueOnce(null).mockResolvedValue(accepted)
    const wrapper = await mountPage()
    const inputs = wrapper.findAll('.v2-pay-detail__input')
    await inputs[0]!.setValue('5')
    await inputs[1]!.setValue('重复支付')
    await wrapper.find('.v2-pay-detail__primary').trigger('tap')
    await flushPromises()
    expect(hoisted.money.refundPayment).toHaveBeenCalledWith('pay-1', { refundAmountMinor: 500, currency: 'CNY', reason: '重复支付' })
    expect(hoisted.money.getPayment).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('退款单')
    expect(wrapper.find('.v2-pay-detail__secondary').exists()).toBe(true)
  })

  it('提交失败：如实显示错误，不把失败当成功', async () => {
    hoisted.money.refundPayment.mockRejectedValueOnce(new Error('渠道拒绝'))
    const wrapper = await mountPage()
    const inputs = wrapper.findAll('.v2-pay-detail__input')
    await inputs[0]!.setValue('5')
    await inputs[1]!.setValue('重复支付')
    await wrapper.find('.v2-pay-detail__primary').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('退款申请提交失败')
    expect(hoisted.money.getPayment).toHaveBeenCalledTimes(1)
  })

  it('刷新退款状态：按退款单 id 拉最新进度并重载详情；失败如实报错', async () => {
    const accepted = { id: 'r-9', refundAmountMinor: 500, currency: 'CNY', status: 'REQUESTED', createdAt: '2026-11-02T00:00:00' }
    hoisted.money.refundPayment.mockResolvedValue(accepted)
    hoisted.money.getLatestRefund.mockResolvedValueOnce(null).mockResolvedValue(accepted)
    const wrapper = await mountPage()
    const inputs = wrapper.findAll('.v2-pay-detail__input')
    await inputs[0]!.setValue('5')
    await inputs[1]!.setValue('重复支付')
    await wrapper.find('.v2-pay-detail__primary').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-pay-detail__secondary').trigger('tap')
    await flushPromises()
    expect(hoisted.money.getRefund).toHaveBeenCalledWith('r-9')
    expect(hoisted.money.getPayment).toHaveBeenCalledTimes(3)

    hoisted.money.getRefund.mockRejectedValueOnce(new Error('退款查询超时'))
    await wrapper.find('.v2-pay-detail__secondary').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('退款状态刷新失败')
  })
})
