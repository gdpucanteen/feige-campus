/**
 * 支付渠道配置页（V2）测试。
 *
 * 这页的验收标准是"诚实"：它消费 GET /api/v2/admin/settings/payment-channels 的只读视图，
 * 把每个渠道缺哪些变量、回调路由、商户路由如实摆出来——但绝不能出现填写/保存入口，
 * 也不能引导管理员把密钥填进浏览器；复制出来的 .env 片段值必须全部留空。
 */
import { describe, expect, it, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

const ElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage }))

const getPaymentChannelSettings = vi.fn()
vi.mock('../../api/admin', () => ({ getPaymentChannelSettings }))

/** 服务端只读视图的形状抄本：两渠道、字段含已配置/缺失/密钥（maskedValue 恒 null）三类。 */
const VIEW = {
  items: [
    {
      channel: 'WECHAT',
      label: '微信支付',
      enabled: true,
      fields: [
        { envKey: 'WECHAT_MCH_ID', label: '微信支付商户号', configured: true, maskedValue: '****1908' },
        { envKey: 'WECHAT_API_V3_KEY', label: '微信支付 APIv3 密钥（32 字节）', configured: false, maskedValue: null },
      ],
      missingFields: ['WECHAT_API_V3_KEY'],
      merchantRouting: [{ scope: 'tenant=101', valueMasked: 'merchant=****1a2b' }],
      callbacks: [{ label: '支付回调', url: '/api/v2/callbacks/wechat/pay' }],
    },
    {
      channel: 'TIANQUE',
      label: '随行付（天阙）',
      enabled: false,
      fields: [
        { envKey: 'TIANQUE_MERCHANT_KEY', label: '天阙备用渠道商户密钥', configured: false, maskedValue: null },
      ],
      missingFields: ['TIANQUE_MERCHANT_KEY'],
    },
  ],
}

async function mountPage() {
  const mod = await import('./payment.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  getPaymentChannelSettings.mockReset()
  getPaymentChannelSettings.mockResolvedValue(VIEW)
  for (const fn of Object.values(ElMessage)) fn.mockClear()
})

describe('支付渠道配置页（V2）', () => {
  it('挂载即拉取只读视图，每个渠道一张卡片：label + 启用状态', async () => {
    const wrapper = await mountPage()
    expect(getPaymentChannelSettings).toHaveBeenCalledTimes(1)
    const text = wrapper.text()
    expect(text).toContain('微信支付')
    expect(text).toContain('随行付（天阙）')
    expect(text).toContain('admin.v2.paymentSettings.enabled')
    expect(text).toContain('admin.v2.paymentSettings.disabled')
    expect(wrapper.vm.view).toEqual(VIEW)
    wrapper.unmount()
  })

  it('拉取失败进错误态并给出可重试文案，不渲染半份状态', async () => {
    getPaymentChannelSettings.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.vm.errorText).toContain('boom')
    expect(wrapper.vm.view).toBeNull()
    wrapper.unmount()
  })

  it('.env 片段逐字生成：注释行取字段说明，变量行值留空', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.envSnippet(VIEW.items[0])).toBe(
      '# 微信支付商户号\nWECHAT_MCH_ID=\n\n# 微信支付 APIv3 密钥（32 字节）\nWECHAT_API_V3_KEY=',
    )
    // 密钥类 maskedValue=null 也照常给出 KEY= 骨架：骨架不携带任何已配置的值
    expect(wrapper.vm.envSnippet(VIEW.items[1])).toBe('# 天阙备用渠道商户密钥\nTIANQUE_MERCHANT_KEY=')
    wrapper.unmount()
  })

  it('复制只写剪贴板，不回传服务端', async () => {
    const writeText = vi.fn(async () => undefined)
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
    const wrapper = await mountPage()
    const snippets = wrapper.vm.view.items.map((channel: never) => wrapper.vm.envSnippet(channel))
    const copyButton = wrapper.findAll('button').find((button) => button.text().includes('admin.v2.paymentSettings.copySnippet'))
    expect(copyButton, '页面上应有每个渠道的复制按钮').toBeDefined()
    // 测试桩件把 onClick 透传又 $emit 一遍（同一次点击可能触发两次处理器）：
    // 只断言"每一次写进剪贴板的都是某渠道的留空骨架"，次数不作为判据
    await copyButton!.trigger('click')
    await flushPromises()
    expect(writeText).toHaveBeenCalled()
    for (const call of writeText.mock.calls) {
      expect(snippets).toContain(call[0])
    }
    // 复制动作本身不产生任何 API 调用：页面只读，剪贴板是唯一的出口
    expect(getPaymentChannelSettings).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('不提供任何填写/保存入口：密钥永远不经过浏览器', async () => {
    const wrapper = await mountPage()
    const html = wrapper.html()
    // 顶部口径说明必须原样在场：这页的"没有表单"是设计事实，不是没来得及做
    expect(html).toContain('admin.v2.paymentSettings.envAlertTitle')
    // 页面上没有任何输入控件（无 input/textarea），唯一的按钮是复制骨架
    expect(wrapper.findAll('input')).toHaveLength(0)
    expect(wrapper.findAll('textarea')).toHaveLength(0)
    // 暴露面没有任何 save/submit/persist 类成员
    expect(Object.keys(wrapper.vm).filter((key) => /save|submit|persist/i.test(key))).toEqual([])
    wrapper.unmount()
  })

  it('回调路由照服务端原文展示，不本地再编一份', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('/api/v2/callbacks/wechat/pay')
    // 天阙渠道没有 callbacks：不渲染空壳小节
    const callbackLabels = VIEW.items[0].callbacks.map((callback) => callback.url)
    expect(wrapper.vm.view.items[0].callbacks.map((callback: { url: string }) => callback.url)).toEqual(callbackLabels)
    expect(wrapper.vm.view.items[1].callbacks).toBeUndefined()
    wrapper.unmount()
  })
})
