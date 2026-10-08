/**
 * 支付渠道配置页（V2）测试。
 *
 * 这页的验收标准是"诚实"：它是操作说明，不是表单——
 * 必须列出需要的环境变量与回调路由，但绝不能出现保存/提交入口，
 * 也不能引导管理员把密钥填进浏览器。
 */
import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
// 这页不该发任何请求：把 admin api 整体 mock 掉，若页面意外引入会此处无感，但
// 下面会断言暴露面里没有任何可提交的东西。
vi.mock('../../api/admin', () => ({}))

async function mountPage() {
  const mod = await import('./payment.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

describe('支付渠道配置页（V2）', () => {
  it('列出微信支付/天阙所需的全部环境变量（含回调三件套与白名单）', async () => {
    const wrapper = await mountPage()
    const names = wrapper.vm.ENV_ITEMS.map((item: { name: string }) => item.name)
    for (const expected of [
      'WECHAT_APP_ID', 'WECHAT_APP_SECRET', 'WECHAT_MCH_ID', 'WECHAT_API_V3_KEY',
      'WECHAT_MCH_SERIAL_NO', 'WECHAT_CERT_PATH', 'WECHAT_PRIVATE_KEY_PATH',
      'TIANQUE_MERCHANT_KEY', 'PAYMENT_CALLBACK_IP_WHITELIST',
    ]) {
      expect(names, `缺少环境变量说明：${expected}`).toContain(expected)
    }
    const callbacks = wrapper.vm.CALLBACK_ITEMS.map((item: { env: string }) => item.env)
    expect(callbacks).toEqual(['PAYMENT_CALLBACK_URL', 'PAYMENT_CALLBACK_REFUND_URL', 'PAYMENT_CALLBACK_TRANSFER_URL'])
    wrapper.unmount()
  })

  it('回调清单给出服务端真实路由（callbacks/wechat/{pay,refund,transfer}）', async () => {
    const wrapper = await mountPage()
    const paths = wrapper.vm.CALLBACK_ITEMS.map((item: { path: string }) => item.path)
    expect(paths).toEqual([
      '/api/v2/callbacks/wechat/pay',
      '/api/v2/callbacks/wechat/refund',
      '/api/v2/callbacks/wechat/transfer',
    ])
    wrapper.unmount()
  })

  it('不提供任何保存/提交入口：密钥永远不经过浏览器', async () => {
    const wrapper = await mountPage()
    const html = wrapper.html()
    expect(html).not.toContain('保存')
    expect(html).not.toContain('提交')
    // 暴露面只有两张只读清单，没有 action/submit 类成员
    expect(Object.keys(wrapper.vm).sort()).toEqual(['CALLBACK_ITEMS', 'ENV_ITEMS'])
    wrapper.unmount()
  })
})
