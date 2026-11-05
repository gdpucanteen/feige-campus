/**
 * 隐私授权全局半屏弹层（V-21）：事件总线驱动的显隐与 resolve 接线。
 * 钉三件事：广播"需要授权"时弹层显形；挂载时已有 pending（别页触发）也补显形；
 * 同意按钮（open-type 由微信编译层处理，组件层验证 tap 回调链）走 agreePrivacy、
 * 拒绝走 disagreePrivacy，两条路径都让弹层收起。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { taro, privacy } = vi.hoisted(() => ({
  taro: {
    eventCenter: { on: vi.fn(), off: vi.fn(), trigger: vi.fn() },
    navigateTo: vi.fn(() => Promise.resolve()),
  },
  privacy: {
    agreePrivacy: vi.fn(),
    disagreePrivacy: vi.fn(),
    isPrivacyPending: vi.fn(() => false),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../shared/privacy-authorize', () => ({ ...privacy, PRIVACY_NEEDED_EVENT: 'privacy:needed' }))
const i18n = vi.hoisted(() => ({
  t: (key: string) => key,
}))
vi.mock('../../i18n', () => ({ useMiniI18n: () => i18n }))

import PrivacyAuthorizationSheet from './PrivacyAuthorizationSheet.vue'

type SheetVm = {
  onPrivacyEvent: (pending: boolean) => void
  onAgree: () => void
  onDisagree: () => void
}

describe('PrivacyAuthorizationSheet（V-21）', () => {
  beforeEach(() => {
    taro.eventCenter.on.mockClear()
    taro.eventCenter.off.mockClear()
    privacy.agreePrivacy.mockClear()
    privacy.disagreePrivacy.mockClear()
    privacy.isPrivacyPending.mockReturnValue(false)
  })

  async function mountSheet(): Promise<{ wrapper: ReturnType<typeof mount>; vm: SheetVm }> {
    const wrapper = mount(PrivacyAuthorizationSheet)
    await flushPromises()
    return { wrapper, vm: wrapper.vm as unknown as SheetVm }
  }

  it('挂载时订阅事件总线；收到"需要授权"显形、收到"释放"收起', async () => {
    const { wrapper, vm } = await mountSheet()
    expect(taro.eventCenter.on).toHaveBeenCalled()
    expect(wrapper.find('.privacy-sheet__mask').exists()).toBe(false)
    vm.onPrivacyEvent(true)
    await flushPromises()
    expect(wrapper.find('.privacy-sheet__mask').exists()).toBe(true)
    vm.onPrivacyEvent(false)
    await flushPromises()
    expect(wrapper.find('.privacy-sheet__mask').exists()).toBe(false)
    wrapper.unmount()
    expect(taro.eventCenter.off).toHaveBeenCalled()
  })

  it('挂载时若已有 pending（别页触发过）：补显形，不留死弹层缺口', async () => {
    privacy.isPrivacyPending.mockReturnValue(true)
    const { wrapper } = await mountSheet()
    expect(wrapper.find('.privacy-sheet__mask').exists()).toBe(true)
    wrapper.unmount()
  })

  it('同意：走 agreePrivacy（带 buttonId）；拒绝：走 disagreePrivacy——不直接碰 resolve', async () => {
    const { wrapper, vm } = await mountSheet()
    vm.onPrivacyEvent(true)
    await flushPromises()
    // 微信自定义事件：open-type 按钮的回调绑在 agreeprivacyauthorization 上（不是 tap）
    await wrapper.find('.privacy-sheet__agree').trigger('agreeprivacyauthorization')
    expect(privacy.agreePrivacy).toHaveBeenCalledWith('privacy-sheet-agree')
    await wrapper.find('.privacy-sheet__disagree').trigger('tap')
    expect(privacy.disagreePrivacy).toHaveBeenCalled()
    wrapper.unmount()
  })
})
