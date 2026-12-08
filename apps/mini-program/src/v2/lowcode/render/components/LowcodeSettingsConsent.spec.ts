/**
 * 低代码「协议同意」设置卡（2026-11-12 覆盖率补强）。
 *
 * 关心：按"已同意版本 == 当前版本"判定是否已同意（旧版本同意不算）、
 * 未同意才给操作按钮并按 docKey+version 记录、成功后重载、失败如实提示，
 * 以及历史记录的日期格式化与空态。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { computed } from 'vue'
import { LOWCODE_PREVIEW_MODE } from '../preview-mode'

const mocks = vi.hoisted(() => ({
  showToast: vi.fn(() => Promise.resolve()),
  listMyConsents: vi.fn(),
  listConsentsRequired: vi.fn(),
  recordConsent: vi.fn(() => Promise.resolve()),
}))

vi.mock('./taro-lazy', () => ({
  taroRuntime: async () => ({ showToast: mocks.showToast }),
}))

vi.mock('../../../services/api/identity', () => ({
  listMyConsents: (...args: unknown[]) => mocks.listMyConsents(...(args as [])),
  listConsentsRequired: (...args: unknown[]) => mocks.listConsentsRequired(...(args as [])),
  recordConsent: (...args: unknown[]) => mocks.recordConsent(...(args as [])),
}))

// page-utils 静态依赖 @tarojs/taro（jsdom 下加载会炸），组件是懒加载它取错误文案的；
// 单测里给一个同口径实现：Error → message，其余 → 回退文案。
vi.mock('../../../pages/shared/page-utils', () => ({
  errorTextOf: (cause: unknown, fallback: string) =>
    cause instanceof Error && cause.message ? cause.message : fallback,
}))

const REQUIRED = [
  { docKey: 'USER_AGREEMENT', name: '用户协议', version: 'v3' },
  { docKey: 'PRIVACY_POLICY', name: '隐私政策', version: 'v2' },
]

async function mountCard() {
  const mod = await import('./LowcodeSettingsConsent.vue')
  const wrapper = mount(mod.default)
  await flushPromises()
  return wrapper
}

async function mountPreviewCard() {
  const mod = await import('./LowcodeSettingsConsent.vue')
  const wrapper = mount(mod.default, {
    global: { provide: { [LOWCODE_PREVIEW_MODE]: computed(() => true) } },
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mocks.listMyConsents.mockResolvedValue([])
  mocks.listConsentsRequired.mockResolvedValue(REQUIRED)
})

describe('LowcodeSettingsConsent', () => {
  it('未同意任何协议：两条都给操作按钮，历史为空给空态', async () => {
    const wrapper = await mountCard()
    expect(wrapper.findAll('.lowcode-settings-card__action')).toHaveLength(2)
    expect(wrapper.text()).toContain('暂无')
  })

  it('编辑器预览态：不请求账号协议事实，呈现契约允许的空态', async () => {
    const wrapper = await mountPreviewCard()
    expect(mocks.listMyConsents).not.toHaveBeenCalled()
    expect(mocks.listConsentsRequired).not.toHaveBeenCalled()
    expect(wrapper.findAll('.lowcode-settings-card__error')).toHaveLength(0)
    expect(wrapper.text()).toContain('暂无')
  })

  it('已同意当前版本 → 打勾不再给按钮；只同意过旧版本仍算未同意', async () => {
    mocks.listMyConsents.mockResolvedValue([
      { docKey: 'USER_AGREEMENT', version: 'v3', consentedAt: '2026-11-01T02:03:00Z' },
      { docKey: 'PRIVACY_POLICY', version: 'v1', consentedAt: '2026-10-01T02:03:00Z' },
    ])
    const wrapper = await mountCard()
    expect(wrapper.findAll('.lowcode-settings-card__check')).toHaveLength(1)
    expect(wrapper.findAll('.lowcode-settings-card__action')).toHaveLength(1)
  })

  it('点"同意"：按 docKey+版本记录，提示成功并重载', async () => {
    const wrapper = await mountCard()
    await wrapper.findAll('.lowcode-settings-card__action')[0]!.trigger('tap')
    await flushPromises()
    expect(mocks.recordConsent).toHaveBeenCalledWith({ docKey: 'USER_AGREEMENT', version: 'v3' })
    expect(mocks.showToast).toHaveBeenCalled()
    // 首次加载 + 同意后重载
    expect(mocks.listConsentsRequired).toHaveBeenCalledTimes(2)
  })

  it('同意失败：如实提示错误，不打勾、不重载', async () => {
    mocks.recordConsent.mockRejectedValueOnce(new Error('网络不可用'))
    const wrapper = await mountCard()
    await wrapper.findAll('.lowcode-settings-card__action')[0]!.trigger('tap')
    await vi.waitFor(() => expect(mocks.showToast).toHaveBeenCalled())
    const toastArg = (mocks.showToast.mock.calls as unknown[][]).at(-1)?.[0] as { title?: string; icon?: string }
    expect(toastArg.title).toContain('网络不可用')
    expect(toastArg.icon).toBe('none')
    expect(mocks.listConsentsRequired).toHaveBeenCalledTimes(1)
  })

  it('加载失败：显示错误与重试入口，点一下重载成功', async () => {
    mocks.listConsentsRequired.mockRejectedValueOnce(new Error('boom')).mockResolvedValueOnce(REQUIRED)
    const wrapper = await mountCard()
    await vi.waitFor(() => expect(wrapper.find('.lowcode-settings-card__error').exists()).toBe(true))
    await wrapper.find('.lowcode-settings-card__error').trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.lowcode-settings-card__action')).toHaveLength(2)
  })

  it('历史记录：join 当前清单取文档名·版本，未匹配旧记录回落 docKey；时间 yyyy-MM-dd HH:mm，非法原样直出', async () => {
    mocks.listMyConsents.mockResolvedValue([
      { docKey: 'USER_AGREEMENT', version: 'v3', consentedAt: '2026-11-01T02:03:00' },
      { docKey: 'PRIVACY_POLICY', version: 'v2', consentedAt: 'not-a-date' },
      { docKey: 'OLD_DOC', version: 'v1', consentedAt: '2026-10-01T01:02:00' },
    ])
    mocks.listConsentsRequired.mockResolvedValue(REQUIRED)
    const wrapper = await mountCard()
    expect(wrapper.text()).toContain('用户协议 · v3')
    expect(wrapper.text()).toContain('隐私政策 · v2')
    expect(wrapper.text()).toContain('OLD_DOC · v1')
    expect(wrapper.text()).toContain('2026-11-01 02:03')
    expect(wrapper.text()).toContain('not-a-date')
  })
})
