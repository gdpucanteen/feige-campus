import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

const navigateTo = vi.fn()
const showToast = vi.fn()
vi.mock('@tarojs/taro', () => ({
  default: { navigateTo, showToast },
  navigateTo,
  showToast,
}))

vi.mock('./composables', async () => {
  const actual = await vi.importActual<typeof import('./composables')>('./composables')
  return { ...actual }
})

describe('SearchBarBlock', () => {
  it('navigates to the canonical search page by default', async () => {
    const mod = await import('./SearchBarBlock.vue')
    const wrapper = mount(mod.default, {
      props: { block: { id: 'search', type: 'search-bar' }, props: {} },
    })
    const input = wrapper.find('input')
    await input.setValue('校园卡')
    await input.trigger('confirm')
    expect(navigateTo).toHaveBeenCalledWith({ url: '/pages/search/index?keyword=%E6%A0%A1%E5%9B%AD%E5%8D%A1' })
  })

  it('replaces the keyword placeholder in a configured action URL', async () => {
    const mod = await import('./SearchBarBlock.vue')
    const wrapper = mount(mod.default, {
      props: {
        block: { id: 'search', type: 'search-bar' },
        props: { actionType: 'navigate', actionUrl: '/pages/search/index?keyword={keyword}' },
      },
    })
    await wrapper.find('input').setValue('hello world')
    await wrapper.find('input').trigger('confirm')
    expect(navigateTo).toHaveBeenCalledWith({ url: '/pages/search/index?keyword=hello%20world' })
  })
})
