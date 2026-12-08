/**
 * 低代码「通知偏好」设置卡（2026-11-12 覆盖率补强）。
 *
 * 关心：入口跳转、加载三态（loading/ready/error + 点击重试）、
 * 以及"乐观翻转后写服务端、写失败要回读真实状态"这条一致性契约。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { computed } from 'vue'
import { LOWCODE_PREVIEW_MODE } from '../preview-mode'

const mocks = vi.hoisted(() => ({
  navigateTo: vi.fn(() => Promise.resolve()),
  showToast: vi.fn(() => Promise.resolve()),
  getNotificationPreferences: vi.fn(),
  updateNotificationPreferences: vi.fn(),
}))

vi.mock('./taro-lazy', () => ({
  taroRuntime: async () => ({ navigateTo: mocks.navigateTo, showToast: mocks.showToast }),
}))

vi.mock('../../../services/api/content', () => ({
  getNotificationPreferences: (...args: unknown[]) => mocks.getNotificationPreferences(...(args as [])),
  updateNotificationPreferences: (...args: unknown[]) => mocks.updateNotificationPreferences(...(args as [])),
}))

// 组件懒加载 page-utils 取错误文案，而 page-utils 静态依赖 @tarojs/taro（jsdom 下不可用）；
// 这里给同口径替身：Error → message，其余 → 回退文案。
vi.mock('../../../pages/shared/page-utils', () => ({
  errorTextOf: (cause: unknown, fallback: string) =>
    cause instanceof Error && cause.message ? cause.message : fallback,
}))

async function mountCard() {
  const mod = await import('./LowcodeSettingsNotification.vue')
  const wrapper = mount(mod.default)
  await flushPromises()
  return wrapper
}

/** 编辑器画布子树：由 LowcodeNode provide 预览标记，组件不应再打业务接口。 */
async function mountPreviewCard() {
  const mod = await import('./LowcodeSettingsNotification.vue')
  const wrapper = mount(mod.default, {
    global: { provide: { [LOWCODE_PREVIEW_MODE]: computed(() => true) } },
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mocks.getNotificationPreferences.mockResolvedValue({ mutedKinds: [] })
})

describe('LowcodeSettingsNotification', () => {
  it('入口行：点击跳通知设置页', async () => {
    const wrapper = await mountCard()
    await wrapper.find('.lowcode-settings-card__nav').trigger('tap')
    await flushPromises()
    expect(mocks.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/notification-settings/index' })
  })

  it('加载成功：7 类通知逐行渲染，服务端静音的类别开关为关', async () => {
    mocks.getNotificationPreferences.mockResolvedValue({ mutedKinds: ['COMMENT', 'MENTION'] })
    const wrapper = await mountCard()
    const rows = wrapper.findAll('.lowcode-settings-card__row')
    expect(rows).toHaveLength(7)
    const tracks = wrapper.findAll('.lowcode-settings-card__track')
    expect(tracks[0]!.classes()).not.toContain('is-on')
    // 第二行（REPLY）未被静音 → 开
    expect(tracks[1]!.classes()).toContain('is-on')
  })

  it('编辑器预览态：不请求账号偏好，直接渲染全开启构件（无 401 红字）', async () => {
    const wrapper = await mountPreviewCard()
    expect(mocks.getNotificationPreferences).not.toHaveBeenCalled()
    expect(wrapper.findAll('.lowcode-settings-card__row')).toHaveLength(7)
    expect(wrapper.findAll('.lowcode-settings-card__error')).toHaveLength(0)
    wrapper.findAll('.lowcode-settings-card__track').forEach((track) => {
      expect(track.classes()).toContain('is-on')
    })
  })

  it('点击类别：乐观翻转并把全量静音集合写回服务端', async () => {
    mocks.updateNotificationPreferences.mockImplementation(async ({ mutedKinds }: { mutedKinds: string[] }) => ({
      mutedKinds,
    }))
    const wrapper = await mountCard()
    const rows = wrapper.findAll('.lowcode-settings-card__row')
    await rows[1]!.trigger('tap')
    await flushPromises()
    expect(mocks.updateNotificationPreferences).toHaveBeenCalledWith({ mutedKinds: ['REPLY'] })
  })

  it('写失败：提示"设置未生效"并回读服务端状态，界面不留在假态', async () => {
    mocks.getNotificationPreferences
      .mockResolvedValueOnce({ mutedKinds: [] })
      .mockResolvedValueOnce({ mutedKinds: [] })
    mocks.updateNotificationPreferences.mockRejectedValueOnce(new Error('network down'))
    const wrapper = await mountCard()
    await wrapper.findAll('.lowcode-settings-card__row')[1]!.trigger('tap')
    await vi.waitFor(() => expect(mocks.showToast).toHaveBeenCalled())
    await vi.waitFor(() => expect(mocks.getNotificationPreferences).toHaveBeenCalledTimes(2))
    // 回读后仍是"全开"，不能把本地乐观态当已保存
    expect(wrapper.findAll('.lowcode-settings-card__track')[1]!.classes()).toContain('is-on')
  })

  it('加载失败：显示错误与"点击重试"，点击后重载成功', async () => {
    mocks.getNotificationPreferences.mockRejectedValueOnce(new Error('boom')).mockResolvedValueOnce({ mutedKinds: [] })
    const wrapper = await mountCard()
    await vi.waitFor(() => expect(wrapper.find('.lowcode-settings-card__error').exists()).toBe(true))
    await wrapper.find('.lowcode-settings-card__error').trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.lowcode-settings-card__row')).toHaveLength(7)
  })
})
