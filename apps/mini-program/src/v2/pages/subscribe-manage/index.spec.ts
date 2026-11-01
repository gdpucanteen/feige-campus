/**
 * 微信订阅消息管理页用例：
 *  - 配置表加载三态：加载中（spinner）/ 失败（错误态可重试，不伪装成"暂未开通"）/ 成功；
 *  - 成功后渲染四类订阅行（评论/订单/跑腿/互动）；weapp 行尾"重新授权"按钮 → requestSubscribe 后按结果 toast；
 *  - 服务端未配置的 kind → "暂未开通" + 按钮禁用（不假装能授权）；
 *  - H5（TARO_ENV != weapp）→ 不渲染假按钮，行尾显示平台限制说明，且不触发 requestSubscribe。
 *
 * TARO_ENV 口径：页面模块在 import 期读取 process.env.TARO_ENV 决定 weapp/H5 分支，
 * 所以每个用例先设环境变量再动态 import（配 vi.resetModules，同 feed/index.weapp.spec.ts 的做法）。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

const mocks = vi.hoisted(() => ({
  requestSubscribe: vi.fn(),
  showToast: vi.fn(),
  listNotificationSubscriptions: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({ default: { showToast: mocks.showToast } }))

vi.mock('../../shared/subscribe', () => ({
  requestSubscribe: (...a: unknown[]) => mocks.requestSubscribe(...a),
}))

// 页面直连配置端点（区分"加载失败"与"确实未配置"）；shared/subscribe 的缓存表仅供其内部 requestSubscribe 使用
vi.mock('../../services/api/content', () => ({
  listNotificationSubscriptions: (...a: unknown[]) => mocks.listNotificationSubscriptions(...a),
}))

beforeEach(() => {
  vi.resetModules()
  vi.clearAllMocks()
  process.env.TARO_ENV = 'weapp'
  // M2-2：模板表由服务端下发；默认四类都已配置，按钮可点
  mocks.listNotificationSubscriptions.mockResolvedValue({
    items: [
      { kind: 'SOCIAL_COMMENT', subscribeTemplateId: 'tmpl-1' },
      { kind: 'TRADE_ORDER', subscribeTemplateId: 'tmpl-2' },
      { kind: 'ERRAND_ACCEPTED', subscribeTemplateId: 'tmpl-3' },
      { kind: 'SOCIAL_INTERACTION', subscribeTemplateId: 'tmpl-4' },
    ],
  })
  mocks.requestSubscribe.mockResolvedValue({ accepted: ['SOCIAL_COMMENT'], rejected: [] })
})

afterEach(() => {
  delete process.env.TARO_ENV
})

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

describe('v2 订阅消息管理页 · weapp', () => {
  it('配置表加载中 → spinner 相位，加载完成才渲染四类订阅行（不再闪现"暂未开通"）', async () => {
    let resolveConfig!: (value: { items: Array<{ kind: string; subscribeTemplateId: string }> }) => void
    mocks.listNotificationSubscriptions.mockReturnValue(new Promise((resolve) => { resolveConfig = resolve }))
    const mod = await import('./index.vue')
    const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
    expect(wrapper.find('.v2-sub-manage__phase').exists()).toBe(true)
    expect(wrapper.text()).toContain('加载中')
    expect(wrapper.text()).not.toContain('暂未开通')
    resolveConfig({ items: [] })
    await flushPromises()
    expect(wrapper.find('.v2-sub-manage__phase').exists()).toBe(false)
    expect(wrapper.findAll('.v2-sub-manage__row').length).toBe(4)
    wrapper.unmount()
  })

  it('渲染四类订阅行与重新授权按钮', async () => {
    const wrapper = await mountPage()
    expect(wrapper.findAll('.v2-sub-manage__row').length).toBe(4)
    expect(wrapper.text()).toContain('重新授权')
    wrapper.unmount()
  })

  it('点授权 → requestSubscribe 该类 + 已授权 toast', async () => {
    const wrapper = await mountPage()
    const btn = wrapper.findAll('.v2-sub-manage__row button')[0]
    await btn.trigger('tap')
    await flushPromises()
    expect(mocks.requestSubscribe).toHaveBeenCalledWith(['SOCIAL_COMMENT'])
    expect(mocks.showToast).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('未拿到授权 → 静默 toast', async () => {
    mocks.requestSubscribe.mockResolvedValue({ accepted: [], rejected: ['TRADE_ORDER'] })
    const wrapper = await mountPage()
    const btn = wrapper.findAll('.v2-sub-manage__row button')[1]
    await btn.trigger('tap')
    await flushPromises()
    expect(mocks.showToast).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('服务端未配置模板 → 明确显示"暂未开通"且授权按钮禁用（不假装能授权）', async () => {
    mocks.listNotificationSubscriptions.mockResolvedValue({
      items: [{ kind: 'SOCIAL_COMMENT', subscribeTemplateId: 'tmpl-1' }],
    })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('暂未开通')
    const buttons = wrapper.findAll('.v2-sub-manage__row button')
    expect(buttons[0].attributes('disabled')).toBeUndefined()
    expect(buttons[1].attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('配置表加载失败 → 错误态可重试，不伪装成"暂未开通"', async () => {
    mocks.listNotificationSubscriptions.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('重新加载')
    expect(wrapper.text()).not.toContain('暂未开通')
    // 重试成功 → 恢复正常内容
    mocks.listNotificationSubscriptions.mockResolvedValue({
      items: [{ kind: 'SOCIAL_COMMENT', subscribeTemplateId: 'tmpl-1' }],
    })
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.v2-sub-manage__row').length).toBe(4)
    wrapper.unmount()
  })
})

describe('v2 订阅消息管理页 · H5', () => {
  beforeEach(() => {
    process.env.TARO_ENV = 'h5'
  })

  it('不渲染授权假按钮，行尾显示平台限制说明（微信订阅消息仅小程序可用）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.findAll('.v2-sub-manage__row button').length).toBe(0)
    const hints = wrapper.findAll('.v2-sub-manage__row-h5hint')
    expect(hints.length).toBe(4)
    expect(wrapper.text()).toContain('微信小程序端可用')
    wrapper.unmount()
  })

  it('H5 不触发 requestSubscribe（该 API 在 H5 缺失，只能把 kind 归入 rejected）', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    expect(mocks.requestSubscribe).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
