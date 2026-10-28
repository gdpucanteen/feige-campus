/**
 * 用户侧通知设置页用例（2026-10-28 覆盖率攻坚）：
 *  - 首屏拉取开关与免打扰时段并回填；
 *  - 点行切换开关；保存成功 → 回写服务端返回值 + 已保存时间；
 *  - 保存失败 → 错误文案，不吞错。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mocks = vi.hoisted(() => ({
  getUserNotificationSettings: vi.fn(),
  updateUserNotificationSettings: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({ default: {} }))

vi.mock('../../services/api/content', () => ({
  getUserNotificationSettings: (...a: unknown[]) => mocks.getUserNotificationSettings(...a),
  updateUserNotificationSettings: (...a: unknown[]) => mocks.updateUserNotificationSettings(...a),
}))

function settings(overrides: Record<string, unknown> = {}) {
  return {
    commentEnabled: true,
    likeEnabled: true,
    messageEnabled: false,
    followEnabled: true,
    announcementEnabled: false,
    quietStart: '22:00',
    quietEnd: '08:00',
    ...overrides,
  }
}

beforeEach(() => {
  vi.clearAllMocks()
  mocks.getUserNotificationSettings.mockResolvedValue(settings())
  mocks.updateUserNotificationSettings.mockImplementation((body: Record<string, unknown>) => Promise.resolve(settings(body)))
})

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

describe('v2 通知设置页', () => {
  it('首屏回填服务端开关与免打扰时段', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('22:00')
    expect(wrapper.text()).toContain('08:00')
    wrapper.unmount()
  })

  it('点行切换开关，保存时带切换后的全量表单', async () => {
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-notif-settings__switch-row')[0].trigger('tap')
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    expect(mocks.updateUserNotificationSettings).toHaveBeenCalled()
    const body = mocks.updateUserNotificationSettings.mock.calls[0][0]
    expect(body.commentEnabled).toBe(false)
    wrapper.unmount()
  })

  it('保存成功 → 显示已保存时间', async () => {
    const wrapper = await mountPage()
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('已保存')
    wrapper.unmount()
  })

  it('保存失败 → 显示错误文案', async () => {
    mocks.updateUserNotificationSettings.mockRejectedValue(new Error('net'))
    const wrapper = await mountPage()
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('重试')
    wrapper.unmount()
  })

  it('首屏失败 → 错误态', async () => {
    mocks.getUserNotificationSettings.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('重新加载')
    wrapper.unmount()
  })
})
