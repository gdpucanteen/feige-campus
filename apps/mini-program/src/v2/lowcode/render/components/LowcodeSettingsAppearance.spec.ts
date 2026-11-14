/**
 * 低代码「外观/语言」设置卡（2026-11-12 覆盖率补强）。
 *
 * 关心：四语言可选项按当前语言打勾、切换走 locale store；主题/字号网格
 * 按当前偏好打勾，点选后要真的把偏好写下去（不是只改本地 ref）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { ref } from 'vue'

const mocks = vi.hoisted(() => ({
  setLocale: vi.fn((_next: string) => true),
  current: 'zh-CN' as string,
  setTheme: vi.fn(),
  setFontScale: vi.fn(),
  themeMode: 'system' as string,
  fontScale: 'md' as string,
}))

vi.mock('../../../stores/locale', () => ({
  useLocaleStore: () => ({
    get current() { return mocks.current },
    locales: ['zh-CN', 'en-US', 'zh-TW', 'ja-JP'],
    setLocale: (next: string) => mocks.setLocale(next),
  }),
}))

vi.mock('../../../shared/theme', () => ({
  useTheme: () => ({ mode: ref(mocks.themeMode), setTheme: (next: string) => mocks.setTheme(next) }),
  useFontScale: () => ({
    fontScale: ref(mocks.fontScale),
    setFontScale: (next: string) => mocks.setFontScale(next),
  }),
}))

async function mountCard() {
  const mod = await import('./LowcodeSettingsAppearance.vue')
  const wrapper = mount(mod.default)
  await flushPromises()
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mocks.current = 'zh-CN'
  mocks.themeMode = 'system'
  mocks.fontScale = 'md'
})

describe('LowcodeSettingsAppearance', () => {
  it('缺省：语言四选、主题三选、字号五选，且当前值打勾', async () => {
    const wrapper = await mountCard()
    expect(wrapper.findAll('.lowcode-settings-card__row')).toHaveLength(4)
    expect(wrapper.findAll('.lowcode-settings-card__theme')).toHaveLength(3)
    expect(wrapper.findAll('.lowcode-settings-card__font')).toHaveLength(5)
    // 语言打勾 1 个（zh-CN），主题打勾 1 个（system），字号打勾 1 个（md）
    expect(wrapper.findAll('.lowcode-settings-card__check')).toHaveLength(3)
  })

  it('切换语言：点哪一项就把哪一项交给 locale store', async () => {
    const wrapper = await mountCard()
    await wrapper.findAll('.lowcode-settings-card__row')[3]!.trigger('tap')
    expect(mocks.setLocale).toHaveBeenCalledWith('ja-JP')
  })

  it('切换主题：点哪一项就把哪一项写下去', async () => {
    const wrapper = await mountCard()
    await wrapper.findAll('.lowcode-settings-card__theme')[2]!.trigger('tap')
    await flushPromises()
    expect(mocks.setTheme).toHaveBeenCalledWith('dark')
  })

  it('切换字号：点哪一项就把哪一项写下去', async () => {
    const wrapper = await mountCard()
    await wrapper.findAll('.lowcode-settings-card__font')[4]!.trigger('tap')
    await flushPromises()
    expect(mocks.setFontScale).toHaveBeenCalledWith('xxl')
  })

  it('三个区块可单独隐藏：showLanguage/showTheme/showFont 全关时不渲染任何选项', async () => {
    const mod = await import('./LowcodeSettingsAppearance.vue')
    const wrapper = mount(mod.default, { props: { showLanguage: false, showTheme: false, showFont: false } })
    await flushPromises()
    expect(wrapper.findAll('.lowcode-settings-card__row')).toHaveLength(0)
    expect(wrapper.findAll('.lowcode-settings-card__theme')).toHaveLength(0)
    expect(wrapper.findAll('.lowcode-settings-card__font')).toHaveLength(0)
  })
})
