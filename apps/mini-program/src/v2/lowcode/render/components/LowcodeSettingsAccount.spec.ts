/**
 * 低代码「账号与安全」设置卡（2026-11-12 覆盖率补强）。
 *
 * 关心的是**真实行为**，不是样式：
 *  - 协议行点了要带 docKey 跳协议页；
 *  - 注销要"两次确认"，任一次取消都不许发请求；
 *  - 注销成功才清凭证并 relaunch 到登录页；
 *  - 未登录不渲染退出按钮，登录后点退出要先确认再调 logout。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mocks = vi.hoisted(() => ({
  navigateTo: vi.fn(() => Promise.resolve()),
  showModal: vi.fn(),
  showToast: vi.fn(() => Promise.resolve()),
  reLaunch: vi.fn(() => Promise.resolve()),
  deleteAccount: vi.fn(() => Promise.resolve()),
  logout: vi.fn(() => Promise.resolve()),
  clearCache: vi.fn(),
  clearToken: vi.fn(),
  reset: vi.fn(),
  syncFromStorage: vi.fn(),
  markLoggedOut: vi.fn(),
  authenticated: false,
}))

vi.mock('./taro-lazy', () => ({
  taroRuntime: async () => ({
    navigateTo: mocks.navigateTo,
    showModal: mocks.showModal,
    showToast: mocks.showToast,
    reLaunch: mocks.reLaunch,
  }),
}))

vi.mock('../../../services/api/identity', () => ({
  deleteAccount: (...args: unknown[]) => mocks.deleteAccount(...(args as [])),
  logout: (...args: unknown[]) => mocks.logout(...(args as [])),
}))

vi.mock('../../../services/api/client', () => ({
  apiClient: { clearCache: mocks.clearCache },
  createTaroTokenStore: () => ({ clear: mocks.clearToken }),
}))

vi.mock('../../../stores/session', () => ({
  useSessionStore: () => ({
    syncFromStorage: mocks.syncFromStorage,
    get authenticated() { return mocks.authenticated },
    reset: mocks.reset,
  }),
}))

vi.mock('../../../services/auth/silent-login', () => ({
  markLoggedOut: (...args: unknown[]) => mocks.markLoggedOut(...(args as [])),
}))

async function mountCard(props: Record<string, unknown> = {}) {
  const mod = await import('./LowcodeSettingsAccount.vue')
  const wrapper = mount(mod.default, { props })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mocks.authenticated = false
  mocks.showModal.mockResolvedValue({ confirm: false })
})

describe('LowcodeSettingsAccount', () => {
  it('缺省：协议两条 + 注销一条可见，未登录不渲染退出按钮', async () => {
    const wrapper = await mountCard()
    expect(wrapper.text()).toContain('用户协议')
    expect(wrapper.text()).toContain('隐私政策')
    expect(wrapper.text()).toContain('账号注销')
    expect(wrapper.find('.lowcode-settings-card__button').exists()).toBe(false)
  })

  it('点协议行：按 docKey 跳协议页', async () => {
    const wrapper = await mountCard()
    const rows = wrapper.findAll('.lowcode-settings-card__row')
    await rows[0]!.trigger('tap')
    expect(mocks.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/agreement/index?docKey=USER_AGREEMENT' })
    await rows[1]!.trigger('tap')
    expect(mocks.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/agreement/index?docKey=PRIVACY_POLICY' })
  })

  it('注销：第一次确认、第二次取消 → 不发请求，也不跳登录页', async () => {
    mocks.showModal.mockResolvedValueOnce({ confirm: true }).mockResolvedValueOnce({ confirm: false })
    const wrapper = await mountCard()
    await wrapper.find('.lowcode-settings-card__row:nth-of-type(3)').trigger('tap')
    await flushPromises()
    expect(mocks.showModal).toHaveBeenCalledTimes(2)
    expect(mocks.deleteAccount).not.toHaveBeenCalled()
    expect(mocks.reLaunch).not.toHaveBeenCalled()
  })

  it('注销：两次都确认 → 调接口、提示成功、清凭证并回登录页', async () => {
    mocks.showModal.mockResolvedValue({ confirm: true })
    const wrapper = await mountCard()
    const deleteRow = wrapper.findAll('.lowcode-settings-card__row').at(-1)!
    await deleteRow.trigger('tap')
    await flushPromises()
    expect(mocks.deleteAccount).toHaveBeenCalledWith('用户主动在设置页申请注销')
    expect(mocks.showToast).toHaveBeenCalled()
    expect(mocks.clearToken).toHaveBeenCalled()
    expect(mocks.reset).toHaveBeenCalled()
    expect(mocks.clearCache).toHaveBeenCalled()
    expect(mocks.markLoggedOut).toHaveBeenCalledTimes(1)
    expect(mocks.reLaunch).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
  })

  it('注销失败：弹失败框（消息取异常文案），不清凭证、不回登录页', async () => {
    mocks.showModal.mockResolvedValue({ confirm: true })
    mocks.deleteAccount.mockRejectedValueOnce(new Error('账号存在未完成订单，暂时无法注销'))
    const wrapper = await mountCard()
    await wrapper.findAll('.lowcode-settings-card__row').at(-1)!.trigger('tap')
    await flushPromises()
    const lastCall = mocks.showModal.mock.calls.at(-1)?.[0] as { content?: string; showCancel?: boolean }
    expect(lastCall?.content).toContain('账号存在未完成订单')
    expect(lastCall?.showCancel).toBe(false)
    expect(mocks.clearToken).not.toHaveBeenCalled()
    expect(mocks.reLaunch).not.toHaveBeenCalled()
  })

  it('已登录：渲染退出按钮；确认后调 logout 并清凭证', async () => {
    mocks.authenticated = true
    mocks.showModal.mockResolvedValue({ confirm: true })
    const wrapper = await mountCard()
    const button = wrapper.find('.lowcode-settings-card__button')
    expect(button.exists()).toBe(true)
    await button.trigger('tap')
    await flushPromises()
    expect(mocks.logout).toHaveBeenCalledWith({ scope: 'CURRENT_SESSION' }, { skipRetry: true })
    expect(mocks.clearToken).toHaveBeenCalled()
    expect(mocks.markLoggedOut).toHaveBeenCalledTimes(1)
    expect(mocks.reLaunch).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
  })

  it('注销标签文字色缺省走 danger-text 档（非填充档 danger）；dangerColor 透传覆盖时原样使用', async () => {
    const wrapper = await mountCard()
    const label = wrapper.findAll('.lowcode-settings-card__label').at(-1)!
    expect(label.attributes('style')).toContain('var(--feige-danger-text)')
    expect(label.attributes('style')).not.toContain('var(--feige-danger)')

    const override = await mountCard({ dangerColor: '#abcdef' })
    const overrideLabel = override.findAll('.lowcode-settings-card__label').at(-1)!
    // Vue 内联样式把 hex 规范化为 rgb()：#abcdef = rgb(171, 205, 239)
    expect(overrideLabel.attributes('style')).toContain('rgb(171, 205, 239)')
  })
})
